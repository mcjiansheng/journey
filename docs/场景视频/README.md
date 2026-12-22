# 同行 · 人形攻略机下岗记

[下载两分钟成片](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/journey-film.mp4) · [查看 30 个关键画面](storyboard.jpg) · [全部附件](https://github.com/mcjiansheng/journey/releases/tag/scene-video-20261222)

[![小林、小周和阿乐在杭州断桥合影](cover.jpg)](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/journey-film.mp4)

「第一天先去哪儿，几点集合？」小林在群里翻到半夜，只抄下三个地名。出发前，阿乐又问了一遍。小周打开大家一起排的行程，马上就能回答。

## 选哪个文件

| 文件 | 内容 |
| --- | --- |
| [成片 MP4](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/journey-film.mp4) | 1920 × 1080，24 fps，120 秒，带中文对白、字幕和配乐 |
| [剪辑素材 ZIP](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/journey-edit.zip) | 六段 MiniMax H3 原片和提示词、人物参考图、四段高清录屏、22 张截图、五段无声剪辑、配乐、音效、完整混音及剪辑脚本 |
| [原始录屏 ZIP](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/journey-recordings.zip) | 三人独立会话和地图的完整 WebM、高清 MP4、原始采集帧与时间戳、截图及重录脚本 |
| [早期动态分镜 ZIP](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/journey-previz.zip) | 改稿前的白模预演、分镜参考片、首尾帧和 Three.js 工程。旧稿含后来删去的翻车清单等情节 |

## 单独下载高清录屏

1. [小周搜索宝石山，填入第一天 15:00 和入口集合备注](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/01-zhou-search-save.mp4)
2. [小林打开同步后的安排](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/02-lin-received-plan.mp4)
3. [小林把西湖骑行改到第二天](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/03-lin-rain-move.mp4)
4. [小周看到第一天的下一站变为龙井村](https://github.com/mcjiansheng/journey/releases/download/scene-video-20261222/04-zhou-received-rain-update.mp4)

产品画面来自同行网页版。三人使用独立浏览器会话和临时旅程，地图与地点搜索使用高德。双机画面按剧情剪接，群聊和备忘录由后期制作。高清录屏为 780 × 1688。第一版 WebM 的有效画面在左上角 390 × 844 区域。

## 重新剪辑

解压剪辑素材包，按 `intro → before → door → wet → end` 排列 `edit/` 中的五段视频。各段起点依次为 0、32、64、80、102 秒。将 `edit/master.wav` 对齐 0 秒即可还原完整声音。要单独调整配乐或音效，可用 `score/music.wav` 和 `score/fx.wav` 替代混音中的对应部分，原始对白在 `h3/door.mp4` 和 `h3/rain.mp4` 中。

[剪辑脚本](剪辑/)用 Python 和 FFmpeg 制作。将该目录内的文件复制到剪辑包解压后的根目录。已有五段视频和混音时，只需创建 `delivery/` 并运行 `bash export.sh`。若要重画动效，在装有苹方和宋体的 macOS 上准备 Pillow、NumPy、OpenCV 和 FFmpeg，按以下顺序执行。

```sh
mkdir -p delivery
for part in intro before door wet end; do python3 render.py "$part" || exit 1; done
python3 mix.py
bash export.sh
python3 verify.py
```

[配乐脚本](剪辑/score/)另需 Logic 和 GarageBand 的本机乐器库。剪辑包里已有渲染好的音轨。

下载后可用 [SHA256SUMS.txt](SHA256SUMS.txt) 核对文件。GitHub 自动生成的 Source code 压缩包只包含仓库文件，视频与音轨在上方附件中。
