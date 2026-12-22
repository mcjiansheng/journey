set -e
cd "$(dirname "$0")"
printf "file '%s.mp4'\n" intro before door wet end > edit/concat.txt
ffmpeg -loglevel warning -y -f concat -safe 0 -i edit/concat.txt -i edit/master.wav -map 0:v -map 1:a -c:v copy -c:a aac -b:a 256k -ar 48000 -movflags +faststart -metadata title='同行 · 人形攻略机下岗记' -metadata comment='Journey · 校园场景短片' 'delivery/同行-人形攻略机下岗记.mp4'
