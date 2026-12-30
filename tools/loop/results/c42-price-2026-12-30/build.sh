#!/bin/bash
# build.sh <OR-Tools 9.12 の場所> <ソース> <出力>
R=$(cd "$(dirname "$0")/../../../.." && pwd); O=$1
g++ -O2 -DNDEBUG -std=c++20 -DMAGI_HOST_TEST -DMAGI_WITH_CPSAT -DOR_PROTO_DLL= -DUSE_GLOP -DUSE_BOP -w -I $R/tools/native -I $R/app/src/main/cpp -I $O/include "$2" -pthread -L$O/lib -lortools -lprotobuf $(ls $O/lib/libabsl_*.so | sed 's#.*/lib\(.*\)\.so#-l\1#') -Wl,-rpath,$O/lib -o "$3"
