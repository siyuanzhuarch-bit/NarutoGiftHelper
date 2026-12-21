# 领取规则写法（rules/rules.json）

App 按顺序执行每个平台的 `steps`。改完先跑 `python3 tools/check-rules.py`，再把 `version` 加 1 推到 main。
App 每天自动拉取 main 上的规则；`version` 更大、且 `minApp` ≤ App 版本号时才会用。新增步骤类型需要发新 App，并把 `minApp` 提到那个版本号。

## 找字的方式（所有带文字的字段通用）

- 普通文字：屏幕上**包含**这段字就算找到。
- `"exact": true`：必须**完全一样**（比如找「领取」时不要匹配到「已领取」）。
- `"re:正则"`：正则匹配，例如 `"re:\\d+个礼包未领取"`。
- `"region": [上, 下]`：只在屏幕这一段高度里找，0 是顶，1 是底。
- 文字取自控件的文字或无障碍描述，空格会被去掉。图片按钮没有字，用 `tapNear` 按旁边的字定位。

## 通用字段

| 字段 | 作用 |
|---|---|
| `timeout` | 最多等多少毫秒让它出现（默认 5000，`tapRow`/`tapNear` 3000） |
| `after` | 点完等多少毫秒（默认 1500，会随机 ±15%） |
| `optional` | 找不到就跳过，不算失败 |
| `fail` | 找不到时报给用户的话（这一步不是 optional 时，整个平台记为失败并自动截图） |
| `ok` | 成功时记进结果的话 |
| `then` / `else` | 成功 / 找不到时接着做的步骤。写了 `else` 就不算失败 |

## 步骤类型

| op | 必填 | 说明 |
|---|---|---|
| `launch` | `app` | 按桌面名字打开 App，找不到再试 `packages`。默认先回桌面、从首页重新打开（`fresh`），然后等 `wait` 毫秒（默认 6000） |
| `desktop` | `icon` | 回桌面点图标；图标在 `folder`（默认「文件夹」）里也能找到；找不到会左右翻 `pages` 页 |
| `tap` | `t` | 点这段字的中心；`dx`/`dy` 按字高的倍数偏移 |
| `tapRow` | `row`, `btn` | 点和 `row` 在同一行的按钮 `btn`（默认完全匹配），用于「任务名 … 去完成」 |
| `tapNear` | `anchor` | 点 `anchor` 偏移 `dx`/`dy`（字高倍数）处，给没有字的图片按钮用。`sameRowAs` 限定在某段字同一行附近（容差 `rowTol` 倍字高），`pick: "rightmost"` 取最右边那个 |
| `tapAll` | `t` | 反复点所有这样的按钮，最多 `max` 次；找不到时往下翻 `scroll` 次；`guard: true` 时同一位置不重复点；每点一次执行 `each`；`report` 里的 `{n}` 换成次数 |
| `if` | `exists` | 有这段字就做 `then`，否则 `else`（`not: true` 反过来） |
| `scrollTo` | `t` | 翻页直到看到它，最多 `max` 次，`dir` 为 `up`（默认，往下翻内容）或 `down` |
| `backTo` | `t` | 按返回直到看到 `t`；有 `tab` 时优先点底部那个标签（`tabRegion`） |
| `swipe` |  | `dir`：up/down/left/right，`times` 次 |
| `back` / `home` / `wait` |  | 返回 / 回桌面 / 等 `ms` 毫秒 |
| `note` | `msg` | 记一条结果，`level`：ok / warn / fail。warn 和 fail 会自动截图 |
| `stop` |  | 这个平台到此结束（可带 `msg`） |

## 平台字段

`id`（唯一）、`name`、`enabled`（默认勾选）、`maxSeconds`（超时算失败）、`check`（体检时看哪个 App 装没装）、`steps`。
