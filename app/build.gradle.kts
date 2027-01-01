// [Gradle 9移行] AGP 9.0+ の内蔵Kotlinサポートを使用（org.jetbrains.kotlin.android は不要）。
// Compose Compiler のみ独立プラグインとして明示適用（root build.gradle.kts でオーバーライドした
// Kotlin 2.3.21 と版数を一致させる）。
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.magi.app"
    // [Android 17 会話バブル] compileSdk は 36 のまま。当初 37 へ上げたが CI（Release Build）で
    //   sdkmanager が "Failed to find package 'platforms;android-37'" となり当時は未提供だった（run 29385635188）。
    //   [3.426.0 更新] 3.409.12 で SDK リポジトリを直接確認: 素の 'platforms;android-37' は存在せず
    //   'platforms;android-37.0'（stable・revision 2）と 'build-tools;37.0.0' が公開済み＝「未公開」は解消。
    //   残る移行ゲートは (a) compileSdk=37 が AGP 9.1.1 でマイナー付き 37.0 へ解決するかの CI 確認
    //   (b) targetSdk まで上げるかは Android 17 の挙動変更を受け入れる製品判断。Bubbles API は
    //   Android 11/API30+ で minSdk 36 なら常時利用可のため、バブル機能は 36 で完全に動作する＝機能上の利得ゼロ。
    compileSdk = 36
    // [ネイティブ加速] NDK を明示固定（CI と開発環境で同一ビルドを保証。AGP の既定NDKに追従させない）。
    ndkVersion = "26.1.10909125"

    defaultConfig {
        applicationId = "com.magi.app"
        minSdk = 36
        targetSdk = 36
        versionCode = 1176
        versionName = "3.727.207"
        // [ネイティブ加速] minSdk 36（Android 16+）の実機は arm64 のみ対象で十分。
        //   .so が無い環境でも NativeBridge が false を返し Kotlin パスで全機能が動く。
        //   MAGI_ABI＝測定用に仮想のスマホ（x86_64）向けに組むときだけ（tools/probe/photo_strike.sh）。
        ndk { abiFilters += listOf(System.getenv("MAGI_ABI")?.takeIf { it.isNotBlank() } ?: "arm64-v8a") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // [CP-SAT] OR-Tools を ABI ごとに組んだ置き場（<dir>/arm64-v8a）。CI の android-sdk.yml・release-build.yml が作って渡す。無ければ CP-SAT なしで組む。
        System.getenv("MAGI_ORTOOLS_ANDROID")?.takeIf { it.isNotBlank() && file(it).exists() }?.let { dir ->
            externalNativeBuild { cmake { arguments += "-DMAGI_ORTOOLS_PREFIX=$dir/arm64-v8a" } }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // [上書きインストール] 旧: 常にデバッグ鍵で署名＝CI ランナーごとに使い捨ての鍵が生成され、ビルドの
    //   たびに署名が変わって既存アプリへの上書きが「署名不一致」で失敗していた。CI が Secrets から復元した
    //   固定鍵（MAGI_KEYSTORE_FILE ほか）があればそれで署名する。無ければ従来どおりデバッグ鍵（上書き不可）。
    val magiKeystore = System.getenv("MAGI_KEYSTORE_FILE")?.takeIf { it.isNotBlank() && file(it).exists() }
    if (magiKeystore != null) {
        signingConfigs {
            create("magiRelease") {
                storeFile = file(magiKeystore)
                storePassword = System.getenv("MAGI_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("MAGI_KEY_ALIAS")
                keyPassword = System.getenv("MAGI_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            signingConfig = signingConfigs.getByName(if (magiKeystore != null) "magiRelease" else "debug")
            // No shrinking for this personal-test build. proguardFiles() is intentionally omitted:
            // it is ignored while isMinifyEnabled = false and only invites the false impression that
            // shrink rules are active. Re-add it together with isMinifyEnabled = true for a store build.
            isMinifyEnabled = false
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // [Gradle 9移行] kotlinOptions{jvmTarget}は撤去。内蔵Kotlinは既定で
    // android.compileOptions.targetCompatibility(=17, 上記)からjvmTargetを継承するため明示不要
    // （公式ドキュメント確認: "You don't need to explicitly set jvmTarget... it defaults to
    // android.compileOptions.targetCompatibility"）。composeOptions.kotlinCompilerExtensionVersion は
    // Compose Compiler の独立プラグイン化(Kotlin 2.0+)で不要（版数は root build.gradle.kts の
    // org.jetbrains.kotlin.plugin.compose(2.3.21) が管理）。
    buildFeatures { compose = true }
    // JUnit をコア数の JVM へ振り分ける（1 本だと v6-engine-check のテストが約 19 分。ホストの hosttest.sh も同じく JVM を分けて回す）。
    //   JVM ごとに別プロセスなので、グローバルな設定（ObjectiveWeights.method・PolishGate 等）を書き換えるテストどうしも干渉しない。
    testOptions {
        unitTests.all {
            it.maxParallelForks = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
            it.maxHeapSize = "2g"
        }
    }
    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}") } }

    // This release variant is a personal-test APK signed with the fixed CI key or the debug key (see signingConfigs),
    // not a Play-store build. `lintVitalRelease` aborts the APK on any *fatal* lint issue, which only
    // blocks the test build without adding value here. Don't fail the build on lint; still emit the
    // HTML/XML report so issues remain inspectable in app/build/reports/.
    lint {
        checkReleaseBuilds = false
        abortOnError = false
        htmlReport = true
        xmlReport = true
        // TextConcatSpace＝英語の空白抜けの検査で、日本語の文には当たらない。ChromeOsAbiSupport＝arm64 のスマホだけが対象（上の abiFilters）。
        disable += setOf("TextConcatSpace", "ChromeOsAbiSupport")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.02")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    // 端末内の生成 AI（AICore の Gemini Nano）。希望・ルールの文と勤務表の画像の読み取り、ログの要約だけに使う（3.727.141・157、最適化の計算には使わない）
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta5")
    // 端末内の文字の読み取り（日本語）。勤務表の写真の氏名と記号を読む。部品をアプリに入れておく版（Play 開発者サービスが入れる版は、入るまで写真を 1 枚も読めない）
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    // 長時間の最適化計算をバックグラウンドで完遂させる（改善仕様書 §6 / §3.4）
    implementation("androidx.work:work-runtime-ktx:2.9.1")

    testImplementation("junit:junit:4.13.2")
    // Real org.json on the unit-test classpath so StateParser (org.json) runs in JVM tests
    // (android.jar ships only throwing stubs). Used by the Web-golden parity test.
    testImplementation("org.json:json:20240303")
    // 仮想のスマホで写真の読み取りを測る（app/src/androidTest、合否なし）
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

// Surface test stdout (the Web-golden breakdown comparison) in CI console logs.
tasks.withType<Test>().configureEach {
    testLogging {
        showStandardStreams = true
        events("passed", "failed", "skipped")
    }
}
