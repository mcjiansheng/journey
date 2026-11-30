# B2 iOS 验收

`b2-ios-acceptance.mjs` 读取本 worktree 的 `.local/mobile-acceptance/fixture.json`。`B2_EVIDENCE_DIR` 指向主目录的证据目录。后端按 11 号文档使用独立的 4322 端口与数据库。首次运行需要空白板旅程。

XCUITest 在 `JourneyUITests/BoardB2AcceptanceUITests.swift`。先运行 `testCreateDefaultBoardFromNative`，让 iOS 打开空旅程并创建主白板。接着从 `app/` 执行

```sh
B2_EVIDENCE_DIR='<主目录>/.local/evidence/1130-native-B2-fix-ios' \
  npm run test:browser -- ../mobile/tools/b2-ios-acceptance.mjs prepare
```

网页会先查旅程快照，记录原生创建的主白板，再从网页界面添加便签，通过现有操作接口摆好比较场景，并上传 PNG、GIF 原图和静态缩略图。`manifest.json` 列出全部对象、ID、内容、样式和布局。

随后同时运行 `testBoardWebChangesAndViewport` 与

```sh
B2_EVIDENCE_DIR='<主目录>/.local/evidence/1130-native-B2-fix-ios' \
  npm run test:browser -- ../mobile/tools/b2-ios-acceptance.mjs observe '<模拟器 UDID>'
```

XCUITest 与网页脚本通过目录内的 JSON 文件握手。网页修改便签后，已打开的 iOS 白板需要显示新文字。脚本保存同一视口下的网页浅深色截图、原生浅色截图及 GIF 帧采样。测试继续检查百分比切换、100%、120%、离开再返回后的视口、拖动和双指缩放。

然后分别运行 `testDarkBoardAfterSelectingDarkAppearance` 与 `testReducedMotionPlaysOneGIFCycle`。前者通过应用设置切深色并截图。后者通过辅助功能开启减少动态效果，检查播放按钮，点击后播放一次，等按钮重新出现，并恢复跟随系统。

也可用脚本的 `ui-bootstrap`、`ui-main`、`ui-dark`、`ui-motion` 模式分别运行上述四个测试，例如

```sh
B2_EVIDENCE_DIR='<主目录>/.local/evidence/1130-native-B2-fix-ios' \
  npm run test:browser -- ../mobile/tools/b2-ios-acceptance.mjs ui-bootstrap '<模拟器 UDID>'
```

脚本设置 Xcode 目录，使用 worktree 的 `.local/ios-ui` 构建，并把 `.xcresult` 存进证据目录。重跑同一模式前，为已有 `.xcresult` 改名保留。

所有 XCUITest 从 `TEST_RUNNER_B2_EVIDENCE_DIR` 与 `TEST_RUNNER_JOURNEY_FIXTURE_JSON` 接收证据路径和 fixture JSON。命令使用指定模拟器、`-parallel-testing-enabled NO`，避免多个测试同时操作一个应用。

最后运行

```sh
B2_EVIDENCE_DIR='<主目录>/.local/evidence/1130-native-B2-fix-ios' \
  npm run test:browser -- ../mobile/tools/b2-ios-acceptance.mjs compare
```

`compare` 裁切原生画布并生成浅深色并排图，还比对点播前后的缩略图与播放画面。脚本还对白板四色笔的内部像素取样，逐点比对浅深色 token。截图辅助工具为相邻的 `b2-ios-crop-stage.swift`、`b2-ios-side-by-side.swift` 和 `b2-ios-sample-colors.swift`。这些文件都随源码入库。

完整 `JourneyTests` 中的 `BoardSyncTests.testBoardRoundTripWithTheLocalServer` 可使用 `JOURNEY_TEST_WEB_NOTE=网页已实时修改 · 无需刷新`。测试结束后执行 `verify-native-note` 模式，网页检查原生写入的便签文字、位置、绿色与锁定状态，截图并保存 `native-note-observed-on-web.json`。

`ui-main` 完成100%/120%缩放后，执行 `verify-media-cache <模拟器 UDID>` 模式。脚本从模拟器应用容器读取专用图片磁盘缓存，按 SHA-256 比对原图与缩略图，每个必须各命中一个文件，结果写入 `ios-media-disk-cache.json`。

`capture-web` 模式可按 `native-ready.json` 单独重拍网页浅深色。脚本在截图前设置主题，写出实际计算的四色值，并只显示 `manifest.json` 中原来的比较对象，以便原生数据层测试新增对象后仍能复现同一场景。像素读取使用 PNG 原始8位通道，保留文件中的 sRGB 数值。
