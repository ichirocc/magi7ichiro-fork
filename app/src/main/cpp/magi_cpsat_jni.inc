// CP-SAT の JNI 入口（MAGI_WITH_CPSAT のときだけ magi_native.cpp の末尾から include）。Kotlin `CpsatBridge` が呼ぶ。
//   作成 → 解く（呼び出し側のスレッドで終わるまで戻らない）／別スレッドから最良と下限を読む・止める → 破棄。
//   問題のハンドル（nativeCreateProblem）はジョブより長く生かすこと（ジョブは MagiProblem を参照するだけ）。
#include "magi_cpsat.h"
#include <mutex>

namespace {
struct CpsatJob {
    const MagiProblem* p;
    std::atomic<bool> stop{false};
    std::mutex mu;
    std::vector<int> best;
    long long version = 0, hard = -1, weighted = -1, weightedBound = -1, hardBound = -1;
    bool hardProven = false;
};
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatCreate(JNIEnv*, jclass, jlong problemHandle) {
    if (problemHandle == 0) return 0;
    auto* j = new CpsatJob();
    j->p = reinterpret_cast<MagiProblem*>(problemHandle);
    return reinterpret_cast<jlong>(j);
}

extern "C" JNIEXPORT void JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatDestroy(JNIEnv*, jclass, jlong h) {
    delete reinterpret_cast<CpsatJob*>(h);
}

extern "C" JNIEXPORT void JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatStop(JNIEnv*, jclass, jlong h) {
    if (h != 0) reinterpret_cast<CpsatJob*>(h)->stop.store(true);
}

// 解く。戻り値 [status, hard, weighted, hardBound, weightedBound, hardProven, wallMillis]。最良の盤面は poll で読む。
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatSolve(JNIEnv* env, jclass, jlong h, jintArray hintArr,
                                                 jdouble maxSeconds, jint workers, jlong seed, jlong hardCap) {
    jlongArray out = env->NewLongArray(7);
    if (h == 0 || out == nullptr) return out;
    auto* job = reinterpret_cast<CpsatJob*>(h);
    const MagiProblem& p = *job->p;
    std::vector<int> hint((size_t)p.S * p.T, -1);
    if (hintArr != nullptr && env->GetArrayLength(hintArr) == (jsize)hint.size())
        env->GetIntArrayRegion(hintArr, 0, (jsize)hint.size(), hint.data());
    magi_cpsat::Options o;
    o.maxSeconds = maxSeconds; o.workers = workers; o.randomSeed = seed; o.hardCap = hardCap; o.stop = &job->stop;
    // 少ないワーカーでも下限を担う役を必ず入れる（2 本: 強い線形緩和 max_lp と下限を詰める core。実データ 6 件でギャップが既定の 4 本より小さい、
    //   docs/cpsat_formal.md）。3 本目以降は解を探す役。
    static const char* const kRoles[] = {"max_lp", "core", "default_lp", "quick_restart", "reduced_costs", "pseudo_costs", "no_lp", "lb_tree_search"};
    for (int r = 0; r < std::min<int>(std::max(1, (int)workers), 8); r++) o.subsolvers.push_back(kRoles[r]);
    o.onHard = [job](long long hard, long long bound, bool proven) {
        std::lock_guard<std::mutex> g(job->mu); job->hardBound = bound; job->hardProven = proven;
    };
    o.onBound = [job](long long b) { std::lock_guard<std::mutex> g(job->mu); if (b > job->weightedBound) { job->weightedBound = b; job->version++; } };
    o.onSolution = [job](const std::vector<int>& b, long long hard, long long weighted) {
        std::lock_guard<std::mutex> g(job->mu);
        if (job->hard < 0 || hard < job->hard || (hard == job->hard && weighted < job->weighted)) {
            job->best = b; job->hard = hard; job->weighted = weighted; job->version++;
        }
        return !job->stop.load();
    };
    auto r = magi_cpsat::solve(p, hint, o);
    {
        std::lock_guard<std::mutex> g(job->mu);
        if (!r.board.empty() && (job->hard < 0 || r.hard < job->hard || (r.hard == job->hard && r.weighted < job->weighted))) {
            job->best = r.board; job->hard = r.hard; job->weighted = r.weighted; job->version++;
        }
        if (r.weightedBound > job->weightedBound) { job->weightedBound = r.weightedBound; job->version++; }
        if (r.hardBound >= 0) { job->hardBound = r.hardBound; job->hardProven = r.hardProven; }
    }
    jlong vals[7] = {r.status, r.hard, r.weighted, r.hardBound, r.weightedBound, r.hardProven ? 1 : 0, (jlong)(r.wallSeconds * 1000)};
    env->SetLongArrayRegion(out, 0, 7, vals);
    return out;
}

// 最終盤面の解き直しで、窓（職員数人×数日）に使う時間の割合（%）。測定は docs/cpsat_formal.md「最終盤面の解き直し」。
static constexpr int kPolishWindowPct = 50;

// 一部だけ解き直す（magi_cpsat::improve）。戻り値 [iters, accepted, optimal, hard, weighted, startWeighted, wallMillis]。
//   最良の盤面は poll で読む（hard・weighted はエンジンの採点＝必須の重み込み・fair 込み）。止めるのは nativeCpsatStop。
static jlongArray cpsatImproveImpl(JNIEnv* env, jlong h, jintArray startArr, jdouble maxSeconds, jint threads, jlong seed,
                                   int cohortK, jlong evenPoints = 0, jintArray evenArr = nullptr, int dayLo = -1, int dayHi = -1, jlong targetPoints = 0) {
    jlongArray out = env->NewLongArray(7);
    if (h == 0 || out == nullptr) return out;
    auto* job = reinterpret_cast<CpsatJob*>(h);
    std::unique_ptr<MagiProblem> aimed;   // 目安の回数・個人の合計の点だけを替えた写し（元の問題の点は変えない）
    if (targetPoints > 0) { aimed = std::make_unique<MagiProblem>(*job->p); aimed->w.apt = aimed->w.c2 = targetPoints; }
    const MagiProblem& p = aimed ? *aimed : *job->p;
    std::vector<int> start((size_t)p.S * p.T, -1);
    if (startArr == nullptr || env->GetArrayLength(startArr) != (jsize)start.size()) return out;
    env->GetIntArrayRegion(startArr, 0, (jsize)start.size(), start.data());
    magi_cpsat::ImproveOptions io;
    io.maxSeconds = maxSeconds; io.threads = threads; io.randomSeed = seed; io.stop = &job->stop;
    if (cohortK <= 0) {
        if (targetPoints <= 0) {
            if (evenPoints <= 0 || evenArr == nullptr || env->GetArrayLength(evenArr) != (jsize)p.K) return out;
            io.evenPoints = evenPoints;
            io.evenShifts.assign((size_t)p.K, 0);
            env->GetIntArrayRegion(evenArr, 0, (jsize)p.K, io.evenShifts.data());
        }
        io.keepRangeOut = true;   // 個人の下限・上限からの外れ量を、開始の盤面より増やさない
        io.skipProven = true;
    } else io.wideCohort = true;
    io.onBest = [job](const std::vector<int>& b, long long hard, long long weighted) {
        std::lock_guard<std::mutex> g(job->mu);
        job->best = b; job->hard = hard; job->weighted = weighted; job->version++;
    };
    if (cohortK > 0) io.subSeconds = 3.0;
    const auto r = dayLo >= 0 ? magi_cpsat::solveDays(p, start, io, dayLo, dayHi) : cohortK > 0 ? magi_cpsat::polishBoard(p, start, io, cohortK, kPolishWindowPct) : magi_cpsat::improve(p, start, io);
    {
        std::lock_guard<std::mutex> g(job->mu);
        if (!r.board.empty()) { job->best = r.board; job->hard = r.hard; job->weighted = r.weighted; job->version++; }
    }
    jlong vals[7] = {r.iters, r.accepted, r.optimal, r.hard, r.weighted, r.startWeighted, (jlong)(r.wallSeconds * 1000)};
    env->SetLongArrayRegion(out, 0, 7, vals);
    return out;
}

// 最終盤面の解き直し（magi_cpsat::polishBoard、K 人の組と職員数人×数日の窓）。戻り値は cpsatImproveImpl。
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatCohort(JNIEnv* env, jclass, jlong h, jintArray startArr,
                                                  jdouble maxSeconds, jint threads, jlong seed, jint k) {
    return cpsatImproveImpl(env, h, startArr, maxSeconds, threads, seed, k > 0 ? (int)k : 3);
}

// グループ内の回数をそろえる（ImproveOptions::evenPoints）。evenShifts は K 個（0 以外がそろえるシフト）。戻り値は cpsatImproveImpl（重みは evenPoints で見た点）。
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatEven(JNIEnv* env, jclass, jlong h, jintArray startArr,
                                                jdouble maxSeconds, jint threads, jlong seed, jlong evenPoints, jintArray evenShifts) {
    return cpsatImproveImpl(env, h, startArr, maxSeconds, threads, seed, 0, evenPoints, evenShifts);
}

// 目安の回数に近づける（目安の回数との差・個人の合計の 1 件を points 点と見る）。戻り値は cpsatImproveImpl（重みは points で見た点）。
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatTarget(JNIEnv* env, jclass, jlong h, jintArray startArr,
                                                  jdouble maxSeconds, jint threads, jlong seed, jlong points) {
    if (points <= 0) return env->NewLongArray(7);
    return cpsatImproveImpl(env, h, startArr, maxSeconds, threads, seed, 0, 0, nullptr, -1, -1, points);
}

// lo〜hi 日×全員だけを 1 回解く（magi_cpsat::solveDays）。戻り値は cpsatImproveImpl。
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatDays(JNIEnv* env, jclass, jlong h, jintArray startArr,
                                                jdouble maxSeconds, jint threads, jlong seed, jint lo, jint hi) {
    return cpsatImproveImpl(env, h, startArr, maxSeconds, threads, seed, 3, 0, nullptr, std::max(0, (int)lo), (int)hi);
}

// 読む。戻り値 [version, hard, weighted, weightedBound, hardBound, hardProven]。version が変わっていて out の長さが S*T なら盤面も写す。
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatPoll(JNIEnv* env, jclass, jlong h, jlong knownVersion, jintArray outBoard) {
    jlongArray out = env->NewLongArray(6);
    if (h == 0 || out == nullptr) return out;
    auto* job = reinterpret_cast<CpsatJob*>(h);
    std::lock_guard<std::mutex> g(job->mu);
    if (job->version != knownVersion && outBoard != nullptr && !job->best.empty() &&
        env->GetArrayLength(outBoard) == (jsize)job->best.size())
        env->SetIntArrayRegion(outBoard, 0, (jsize)job->best.size(), job->best.data());
    jlong vals[6] = {job->version, job->hard, job->weighted, job->weightedBound, job->hardBound, job->hardProven ? 1 : 0};
    env->SetLongArrayRegion(out, 0, 6, vals);
    return out;
}

// 上限 0 の日の救済（magi_cpsat::dayCapRelief）。戻り値 [hard, 上限 0 の日に置いた数, 証明（1＝必須が最少・2＝置いた数が最少、の和）, wallMillis, 盤面 S*T]。必須が減らなければ長さ 4（hard=-1。証明の 1 は、もう減らないと分かった印）。
extern "C" JNIEXPORT jintArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatDayCapRelief(JNIEnv* env, jclass, jlong h, jintArray inputArr, jlong inputHard,
                                                        jdouble maxSeconds, jint workers, jlong seed) {
    std::vector<jint> flat{-1, -1, 0, 0};
    if (h != 0 && inputArr != nullptr) {
        auto* job = reinterpret_cast<CpsatJob*>(h);
        const MagiProblem& p = *job->p;
        std::vector<int> input((size_t)p.S * p.T, -1);
        if (env->GetArrayLength(inputArr) == (jsize)input.size()) {
            env->GetIntArrayRegion(inputArr, 0, (jsize)input.size(), input.data());
            magi_cpsat::Options o;
            o.maxSeconds = maxSeconds; o.workers = workers; o.randomSeed = seed; o.stop = &job->stop;
            const auto r = magi_cpsat::dayCapRelief(p, input, inputHard, o);
            flat[3] = (jint)(r.wallSeconds * 1000);
            flat[2] = (r.hardProven ? 1 : 0) + (r.capProven ? 2 : 0);
            if (!r.board.empty()) {
                flat[0] = (jint)r.hard; flat[1] = (jint)r.capPlaced;
                flat.insert(flat.end(), r.board.begin(), r.board.end());
            }
        }
    }
    jintArray out = env->NewIntArray((jsize)flat.size());
    if (out != nullptr) env->SetIntArrayRegion(out, 0, (jsize)flat.size(), flat.data());
    return out;
}

// 必須違反の原因（S4）。戻り値 [核の数, 各核: minimal(0/1), 件数, 件数×(kind, i, j, k, rule)]。
extern "C" JNIEXPORT jintArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatExplain(JNIEnv* env, jclass, jlong problemHandle, jintArray inputArr,
                                                   jint maxCores, jdouble secondsPerSolve, jint workers, jdouble totalSeconds) {
    std::vector<jint> flat{0};
    if (problemHandle != 0) {
        const MagiProblem& p = *reinterpret_cast<MagiProblem*>(problemHandle);
        std::vector<int> input((size_t)p.S * p.T, -1);
        if (inputArr != nullptr && env->GetArrayLength(inputArr) == (jsize)input.size())
            env->GetIntArrayRegion(inputArr, 0, (jsize)input.size(), input.data());
        magi_cpsat::HardExplainer ex(p, input);
        const auto cores = ex.explain(maxCores, secondsPerSolve, workers, totalSeconds);
        flat[0] = (jint)cores.size();
        for (const auto& c : cores) {
            flat.push_back(c.minimal ? 1 : 0); flat.push_back((jint)c.causes.size());
            for (const auto& x : c.causes) { flat.push_back(x.kind); flat.push_back(x.i); flat.push_back(x.j); flat.push_back(x.k); flat.push_back(x.rule); }
        }
    }
    jintArray out = env->NewIntArray((jsize)flat.size());
    if (out != nullptr) env->SetIntArrayRegion(out, 0, (jsize)flat.size(), flat.data());
    return out;
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatWishLadder(JNIEnv* env, jclass, jlong problemHandle, jintArray inputArr, jint workers, jdouble seconds) {
    std::vector<jint> flat{0};
    if (problemHandle != 0) {
        const MagiProblem& p = *reinterpret_cast<MagiProblem*>(problemHandle);
        std::vector<int> input((size_t)p.S * p.T, -1);
        if (inputArr != nullptr && env->GetArrayLength(inputArr) == (jsize)input.size())
            env->GetIntArrayRegion(inputArr, 0, (jsize)input.size(), input.data());
        const auto w = magi_cpsat::HardExplainer(p, input, true).wishLadder(seconds, workers);
        flat[0] = w.proven ? 1 : 0;
        for (const auto& r : w.rungs) {
            flat.push_back((jint)r.hard); flat.push_back(r.capDays); flat.push_back((jint)r.wishes.size());
            for (const auto& x : r.wishes) { flat.push_back(x.i); flat.push_back(x.j); flat.push_back(x.k); }
        }
    }
    jintArray out = env->NewIntArray((jsize)flat.size());
    if (out != nullptr) env->SetIntArrayRegion(out, 0, (jsize)flat.size(), flat.data());
    return out;
}

// 戻り値 [下限, 見つけた最少（-1＝無し）, 必須の件数の上限]。
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatFreeDayFloor(JNIEnv* env, jclass, jlong h, jintArray boardArr, jlong hardCap, jboolean fixedCounts, jdouble seconds, jint workers) {
    jlong v[3] = {0, -1, -1};
    if (h != 0 && boardArr != nullptr) {
        auto* job = reinterpret_cast<CpsatJob*>(h);
        const MagiProblem& p = *job->p;
        std::vector<int> board((size_t)p.S * p.T, -1);
        if (env->GetArrayLength(boardArr) == (jsize)board.size()) {
            env->GetIntArrayRegion(boardArr, 0, (jsize)board.size(), board.data());
            magi_cpsat::Options o; o.maxSeconds = seconds; o.workers = workers; o.stop = &job->stop;
            const auto r = magi_cpsat::freeDayFloor(p, board, hardCap, fixedCounts == JNI_TRUE, o);
            v[0] = r.lo; v[1] = r.hi; v[2] = r.hard;
        }
    }
    jlongArray out = env->NewLongArray(3);
    if (out != nullptr) env->SetLongArrayRegion(out, 0, 3, v);
    return out;
}

// 全員がそろう日の 1 つの窓をそろえる（magi_cpsat::allHandsWeek）。戻り値 [状態, 盤面 S*T]、見つからなければ長さ 1（状態 3＝この範囲には無い）。
extern "C" JNIEXPORT jintArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatAllHandsWeek(JNIEnv* env, jclass, jlong h, jintArray startArr, jint rule, jint win,
                                                        jdouble maxSeconds, jint workers, jlong seed) {
    std::vector<jint> flat{0};
    if (h != 0 && startArr != nullptr) {
        auto* job = reinterpret_cast<CpsatJob*>(h);
        const MagiProblem& p = *job->p;
        std::vector<int> start((size_t)p.S * p.T, -1);
        if (env->GetArrayLength(startArr) == (jsize)start.size()) {
            env->GetIntArrayRegion(startArr, 0, (jsize)start.size(), start.data());
            magi_cpsat::Options o;
            o.maxSeconds = maxSeconds; o.workers = workers; o.randomSeed = seed; o.stop = &job->stop;
            const auto r = magi_cpsat::allHandsWeek(p, start, rule, win, o);
            flat[0] = r.status;
            flat.insert(flat.end(), r.board.begin(), r.board.end());
        }
    }
    jintArray out = env->NewIntArray((jsize)flat.size());
    if (out != nullptr) env->SetIntArrayRegion(out, 0, (jsize)flat.size(), flat.data());
    return out;
}

// 個人の下限・上限からの外れを 1 回以上減らす（magi_cpsat::rangeFix）。戻り値 [状態, 盤面 S*T]、見つからなければ長さ 1（状態 3＝どの 3 人の組にも無い）。
extern "C" JNIEXPORT jintArray JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatRangeFix(JNIEnv* env, jclass, jlong h, jintArray startArr, jint staff, jint shift,
                                                     jdouble maxSeconds, jint workers, jlong seed) {
    std::vector<jint> flat{0};
    if (h != 0 && startArr != nullptr) {
        auto* job = reinterpret_cast<CpsatJob*>(h);
        const MagiProblem& p = *job->p;
        std::vector<int> start((size_t)p.S * p.T, -1);
        if (env->GetArrayLength(startArr) == (jsize)start.size()) {
            env->GetIntArrayRegion(startArr, 0, (jsize)start.size(), start.data());
            magi_cpsat::Options o;
            o.maxSeconds = maxSeconds; o.workers = workers; o.randomSeed = seed; o.stop = &job->stop;
            const auto r = magi_cpsat::rangeFix(p, start, staff, shift, o);
            flat[0] = r.status;
            flat.insert(flat.end(), r.board.begin(), r.board.end());
        }
    }
    jintArray out = env->NewIntArray((jsize)flat.size());
    if (out != nullptr) env->SetIntArrayRegion(out, 0, (jsize)flat.size(), flat.data());
    return out;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_magi_app_v6_CpsatBridge_nativeCpsatAvailable(JNIEnv*, jclass) { return JNI_TRUE; }
