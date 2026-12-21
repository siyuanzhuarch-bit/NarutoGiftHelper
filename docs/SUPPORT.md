# 售后排查流程（给 Claude / GPT）

## 信息从哪来

用户不需要手动描述问题，下面这些都是自动产生的：

1. **运行报告**（结果弹窗「复制报告」，或私有仓库 `NarutoGiftHelper-diag/runs/<日期>/<编号>/report.md`）：
   App 版本、规则版本、设备、每个平台的每一步（点了什么、坐标、等了多久），以及出错时**屏幕上所有文字和位置**。
2. **证据**（`evidence/`）：每次失败或 warn 自动保存 `*.txt`（屏幕文字）和 `*.jpg`（截图，安卓 11+）。
3. **诊断包**：上面两样 + `app.log` + 正在用的在线规则，打成一个 zip。

## 判断问题在哪

| 现象 | 多半是 | 怎么修 |
|---|---|---|
| 报告里屏幕文字有目标字，但写法不同（如「一键领取 」「领 取」「立即领取>」） | 平台改了文案 | 改 `rules.json` 里的字或改成 `re:` |
| 屏幕文字里根本没有这个按钮的字，截图里有 | 按钮是图片 | 用 `tapNear` 以旁边的字定位 |
| 屏幕文字只有很少几条 | 该页面不给无障碍读字 | 看报告里「截图识别（OCR）」那一段：有字就改规则用那段的写法；OCR 也读错时用 `re:` 或换附近的字 |
| 弹窗后面的字被当成「已到首页」 | 变暗的背景也能被读到 | 给 `clearPopups` 加这个弹窗上的词到 `adCues` 或 `closers` |
| 找到了也点了，但页面没反应 | 点的位置不对或页面还没加载完 | 加大 `after`/`timeout`，或换点同一行的另一个元素 |
| 打开 App 后停在上次的页面 | `fresh` 不起作用 | 在 `launch` 后加 `backTo` 回首页 |
| 「无障碍服务断开了」 | 系统省电关了服务 | 让用户在体检里把电池改为不限制 |
| 福利站找不到图标 | 桌面图标被挪走/改名 | 改 `desktop` 的 `icon` / `folder`，或让用户放回 |

## 修完怎么发

- **只改规则**：改 `rules/rules.json`，`version` +1，跑 `python3 tools/check-rules.py`，推 main。
  用户打开 App 时自动拉取（也可点「更新领取规则」立刻拉）。不需要重新安装。
- **改了代码**：`android/AndroidManifest.xml` 里 `versionCode` +1、`versionName` 改新版本号，推 main。
  Actions 自动构建并发布 Release，App 会提示「有新版本」。
  固定下载链接：`https://github.com/siyuanzhuarch-bit/NarutoGiftHelper/releases/latest/download/NarutoGiftHelper.apk`
- 交付时写明：版本号、下载链接、SHA-256、是否可覆盖安装；修复要等用户实机确认后才算完成。

## 修一处想到同类

改一个平台的「找不到按钮」时，检查其他平台同类步骤（同样的弹窗、同样的「一键领取」、同样的返回逻辑）是否也会遇到，一起改。
