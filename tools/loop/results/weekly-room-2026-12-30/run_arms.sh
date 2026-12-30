# 決めごと: 主比較は base 対 half（同じ 60 秒）。同点を除き、両側符号検定 p<0.05 で勝ち越し、かつ平均の差が負のときだけ次へ進む。
# cv/all は盤面を入れた flat の一覧、wr2 は cpsat_weekly_room
n=0; while read f; do A=(base half whole); for k in 0 1 2; do a=${A[$(((k+n)%3))]}; ./wr2 $f arm 60 $a 1 </dev/null; done; n=$((n+1)); done < cv/all
