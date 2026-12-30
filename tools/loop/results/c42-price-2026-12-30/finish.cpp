#define main parity_main
#include "host_parity_bench.cpp"
#undef main
#include "magi_cpsat.h"
#include "priority_weights.h"
int main(int c, char** a) { MagiProblem p; std::vector<int> b; if (!loadFlat(a[1], p, b)) return 2; setPriority(p); setDayCap(p);
 magi_cpsat::ImproveOptions io; io.maxSeconds = atof(a[2]); io.threads = 4; io.randomSeed = 5; io.skipProven = true; magi_cpsat::HardW hw;
 auto r = magi_cpsat::improve(p, b, io, hw); fprintf(stderr, "%lld -> %lld hard %lld\n", r.startWeighted, r.weighted, r.hard);
 for (int i = 0; i < p.S; i++) { if (i) printf("/"); for (int j = 0; j < p.T; j++) printf("%s%d", j ? "." : "", r.board[i * p.T + j]); } printf("\n"); }
