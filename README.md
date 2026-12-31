<p align="center"><img src="docs/icon.png" width="96" alt="南理课研所图标"></p>

# 南理课研所

一屏查看一周课表，支持南京理工大学研究生系统的课表、考试安排和成绩同步。个人开发的非官方 Android 应用，教务信息以学校发布为准。

**[下载最新 APK](https://github.com/sandrobina99-cpu/njust-course-lab/releases/latest)** · [更新记录](https://github.com/sandrobina99-cpu/njust-course-lab/releases) · Android 8.0 及以上

<p align="center">
  <img src="docs/week.png" width="31%" alt="一周课表，使用虚构示例课程">
  <img src="docs/agenda.png" width="31%" alt="概览和下一节课">
  <img src="docs/settings.png" width="31%" alt="学校同步、课表设置和检查更新">
</p>

## 安装和更新

在发布页选择以 `NJKYS-` 开头、以 `.apk` 结尾的安装包。原「课程表」用户可直接覆盖安装，包名仍为 `com.sol.coursetable`，无需先卸载。全新安装展示五条虚构课程，首次使用请在设置中同步，并核对开学日期和教学周数。

自 2.3.6 起，在 **设置 → 检查更新** 查看最新稳定版及更新说明。点「下载更新」后，首次使用可能需要在系统设置中允许南理课研所安装应用。授权并返回后自动继续。下载过程中可以看到百分比和文件大小，也可以取消。连接失败时可直接重试。

应用校验包名、版本和签名后，将更新交给 Android 系统安装器，随即删除应用缓存中的临时 APK。若下载时离开应用，返回前台后再进入安装确认界面。点系统的「安装」或「更新」即可。不再需要用浏览器下载或手动选择保存位置。此前自行保存、浏览器下载或从聊天接收的安装包不在清理范围内。

检查更新只在点击时连接 GitHub，不发送学号、密码、课表或学校会话。

## 界面和功能

<p align="center"><img src="docs/navigation.gif" width="430" alt="底栏吸附动画逐帧渲染"></p>

- 轻点或左右拖动底栏切换页面，松手后水滴会吸附到最近一项。页面跟随底栏淡入淡出，Android 12 及以上支持过渡中的轻微柔焦。关闭系统动画时直接落位。
- 卡片、课表和底栏共用本地生成的壁纸柔焦图，保留背景颜色。切换页面时无需截图，也不会采集网页或课表内容。
- 默认背景采用蓝紫色渐变。可在「设置 → 课表背景」调整不透明度，已选照片会继续保留。课程色彩按原色相提亮，不更改课表 JSON 中的颜色。

- 课表按可用高度分配 13 节。网格低于 368 dp 时保留纵向滚动，每行至少 25 dp。正常尺寸无需下滑，筛选也不额外占行。
- 点顶部周次选择日期范围，离开当前周后显示「回本周」。今天用薄荷色标记，上课期间显示当前时间线和节次。
- 同时段的课程并排。点击色块可查看班级、教师、上课地点、时间、节次和周次。
- 搜索支持课程名、教师、地点和班级，自动跳到有课的周次。点击筛选标签或按返回键取消。
- 概览包含下一节课、今天的课程、考试安排、成绩和本周统计。点击考试卡片查看全部安排，点成绩卡片进入分学期详情。
- 设置页提供非本周课程开关和课前 10、20、30 或 60 分钟的提醒。可在「学期与学号」编辑学期信息，在「课表背景」选择图片、裁剪、调节不透明度和模糊。
- 「同步研究生系统」直接从学校网页读取课表，无需截图或 AI 密钥。只有截图时，可用「设置 → 同步与数据管理 → 课表数据 → 从图片导入」。

## 成绩

在「概览 → 成绩」查看本学期课程。点学期名称切换到其他学期，顶部固定显示全部学期的两项均分。

<p align="center"><img src="docs/grades.png" width="320" alt="成绩页，虚构的课程和成绩示例"></p>

- 单科分数下方显示研究生系统公布的班级排名。学校同时提供班级人数时显示「班级排名 3/42」，只提供名次时显示「班级第 3 名」。没有有效排名时隐藏。旧版未保存排名，升级后需重新同步成绩。
- 加权平均学分绩 = Σ（成绩 × 学分）÷ Σ 学分。只计算有正学分的百分制成绩。累计值直接使用所有课程的成绩和学分计算。
- 平均分是百分制成绩的算术平均，包含 0 分和缺少学分的数值成绩。优秀、合格等文字成绩仅展示。没有合适的成绩时显示「—」。
- 按手机日期默认选择学期，2 至 7 月为春季，8 月至次年 1 月为秋季。优先使用成绩表中的学年。只有学期代码时，将 1 归入最近已开始的秋季学期，2 归入最近已开始的春季学期，首次归类后保留学年。旧版仅保留学年时建议重新同步。无法分辨学期的记录另列，仍参与累计统计。
- 同一登录账号再次同步时，按本次读到的学期替换数据并保留其他学期。清除登录信息或更换账号会解除历史成绩与登录的关联。点成绩页右上角「说明」可查看公式或清空本机成绩。

## 同步研究生系统

1. 在「设置」点「同步研究生系统」。首次登录输入学号和密码，点「继续」。同一卡片下方的「复制网址」可直接复制学校入口 `https://gsmis.njust.edu.cn/`，无需登录，不含会话参数。
2. 在学校网页输入验证码。想提前离开页面，可在提交前勾选「登录后转后台」，或在识别过程中点「后台检测」。默认会留在网页，识别成功后自动关闭。后台接着检查当前页面，最多检测 30 秒，验证成功后读取课表、考试安排和成绩。
3. 验证码错误或登录失效时请重新打开同步。若留在前台仍未识别，可打开个人课表后点「重新检测」，无需重复提交登录表单。
4. 如果学校将首页重定向到同域名的 HTTP 地址，应用会改用 HTTPS 打开。只在学校的 HTTPS 登录页自动填写凭据。首页显示后，应用会等待侧栏和各查询页加载，再读取数据。
5. 下次同步优先检查现有会话。有效期由学校决定。过期后，已记住密码的用户直接进入网页验证，其他用户需重新输入密码。
6. 如有遗漏，打开「设置 → 同步与数据管理 → 手动补读」，选中对应页面后点「读取本页」。复制同步页面内容时请注意其中的个人信息。

新安装不附带预设学号、密码或 AI 密钥，学校登录账号与课表文件中的学号独立。密码默认不保存，主动勾选后用 Android Keystore 中的密钥加密保存在本机。覆盖安装会保留本机数据，并尝试迁移旧版勾选保存的密码。可在「同步与数据管理」清除登录信息，已导入的课表、考试和成绩会保留。

## 备用方式：从图片导入

在「设置 → 同步与数据管理 → 课表数据」选择「从图片导入」。首次打开会显示 AI 识别设置，配置后可以直接选图，或在「课表数据」中修改「AI 识别设置」。默认内置了这些预设（都走 OpenAI 兼容接口）：

| 服务商 | 接口地址 | 默认模型 |
|---|---|---|
| OpenAI | `https://api.openai.com/v1` | `gpt-4.1-mini` |
| 阿里云百炼 | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-vl-max` |
| 智谱 AI | `https://open.bigmodel.cn/api/paas/v4` | `glm-4v-flash` |
| 硅基流动 | `https://api.siliconflow.cn/v1` | `Qwen/Qwen2.5-VL-72B-Instruct` |
| OpenRouter | `https://openrouter.ai/api/v1` | `google/gemini-3.8-flash` |
| Cloudflare Workers AI | `https://api.cloudflare.com/client/v4/accounts/<Account ID>/ai/v1` | `@cf/qwen/qwen3.8-27b` |
| 自定义 | 任意 OpenAI 兼容地址 | 自己填 |

### Cloudflare Workers AI

Cloudflare 不是直接填 `https://api.cloudflare.com/client/v4/user/tokens/verify`，那个地址只用来验证 Token 是否有效，不是对话接口。

1. 服务商选 **Cloudflare Workers AI**
2. 在 **Cloudflare Account ID** 一栏填控制台里的 32 位账户 ID（Workers AI 页面右侧可以看到）
3. API Key 一栏填 Cloudflare **API Token**（My Profile → API Tokens 创建，至少给 Workers AI 读取权限）
4. 点「获取模型列表」，App 会调用 Cloudflare 的 `/ai/models/search`，并把支持图片输入的模型标上 ★

Cloudflare 的 OpenAI 兼容地址会自动拼成：

```
https://api.cloudflare.com/client/v4/accounts/<Account ID>/ai/v1
```

然后由 App 请求 `/chat/completions`。模型名一般长这样：`@cf/qwen/qwen3.8-27b`、`@cf/meta/llama-4-scout-17b-16e-instruct`；以列表里选到的为准。

Cloudflare 上的 Qwen 默认会思考很久，App 会对 `@cf/` 模型传入 `reasoning_effort: low`，并把识别请求的读取超时放宽到 3 分钟，避免图片稍大就超时。若某个模型不支持这个参数，会自动去掉后重试。

模型必须支持图片输入（视觉模型）。其他服务商不知道模型名也没关系：填好服务商和 API Key 后，点模型一栏右侧的「获取模型列表」，App 会查询并弹出列表，★ 标记的是支持图片的模型。OpenRouter / Cloudflare 会直接读取模型元数据里的 `input_modalities` 来判断是否支持图片，比按名称猜更准。服务商不支持列表接口时仍可手动填写。

「从图片导入」流程：

1. 选课表图片（截图或拍照）
2. 弹窗确认将发送到哪个服务商（会产生少量 API 费用）
3. 得到 JSON 后先在编辑框里核对课程、节次、周次
4. 点「保存并应用」覆盖当前课表

API Key 只保存在本机 SharedPreferences 里，不会写进 APK，也不会上传到别处。

### 没有 API Key：复制提示词给其他 AI

在「AI 识别设置」底部点「没有 API Key？复制提示词到其他 AI」，可以复制一段固定的识别提示词。把它和课表图片一起发给任意支持看图的大模型（ChatGPT、豆包、通义、Gemini 等），让对方按 App 的 JSON 格式返回；复制返回的 JSON，再回到设置 → 同步与数据管理 → 课表数据 → 「导入或导出 JSON」→「从剪贴板粘贴」→「保存并应用」即可。

这条路径完全不需要在 App 里配置 API Key，适合偶尔识别一次课表。提示词已经固定了字段名、星期编号、节次和周次格式，普通对话 AI 也能按格式返回。

## 课表 JSON 格式

设置 → 同步与数据管理 → 课表数据 → 导入或导出 JSON，内容形如：

```json
{
  "title": "2026-2027秋学期",
  "studentId": "",
  "start": "2026-08-24",
  "weeks": 20,
  "courses": [
    {
      "name": "高等数学",
      "class": "示例班",
      "teacher": "陈老师",
      "room": "A-101",
      "day": 1,
      "start": 1,
      "end": 3,
      "color": "#6C5CE7",
      "weeks": [[4, 6], [8, 13]]
    }
  ]
}
```

`day`：1 = 周一 … 7 = 周日；`start` / `end`：第几节（1–13）；`weeks` 也可以写成 `"4-6,8-13"`。
保存后课表、学期名称、开学日期、周数会一起更新。

如果 AI 识别把课程整体写偏了一节，可以在 JSON 里直接改 `start` / `end`，也可以到「设置 → 同步与数据管理」点 **「恢复示例课表」**，用 5 条虚构记录覆盖当前数据（会先弹窗确认）。

## 权限说明

- `INTERNET`：用于访问学校研究生系统、手动检查更新以及可选的 AI 识图请求
- `POST_NOTIFICATIONS`：上课提醒和同步结果通知；Android 13+ 首次打开提醒开关时申请，拒绝后自动关闭提醒
- `RECEIVE_BOOT_COMPLETED`：开机后重新登记上课提醒
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_DATA_SYNC`：在后台检测登录状态并完成同步
- `REQUEST_INSTALL_PACKAGES` 用于用户主动更新时调起系统安装确认界面。
- 不申请存储权限，选图走系统文件选择器
- 不申请相机权限（拍照识图时由系统相机/文件选择器提供图片）
- 允许 HTTP 明文接口，方便连接局域网里的自建 OpenAI 兼容服务；不填就不会用到

## 目录

```
app/
  AndroidManifest.xml
  res/                      图标、颜色、主题
  java/com/sol/coursetable/
    UpdateClient.java       获取最新稳定版及下载进度
    UpdateInstaller.java    校验安装包并提交系统安装会话
    BrowserLauncher.java    打开系统默认浏览器
    ReleaseInfo.java        校验版本号和下载链接
    LocalPassword.java      本机登录密码加密
    GlassBackdrop.java      壁纸的低分辨率柔焦缓存和局部采样
    GlassSurface.java       玻璃材质与圆角高光
    PageTransition.java     页面过渡与连续切换
    LiquidNav.java          底部导航、横向手势和吸附动画
    MainActivity.java       页面、设置、背景裁剪、导入导出、AI 设置、搜索、课程详情
    TimetableGrid.java      自绘课表网格（滚动 / 跟手换周 / 重叠并排 / 时间线 / 高亮）
    CropView.java           背景裁剪视图（缩放、拖动、取景）
    ReminderScheduler.java  上课提醒的闹钟登记
    ReminderReceiver.java   闹钟触发后发通知并续期
    BootReceiver.java       开机 / 应用更新后重建提醒
    AiScheduleImporter.java OpenAI 兼容视觉接口调用
    NjustImporter.java      研究生系统登录页（自动填表 + 手动补读）
    LoginWatcher.java       登录状态轮询、超时和重试
    NjustLogin.java         学校页面与登录表单识别
    NjustPages.java         WebView 配置、注入脚本、菜单链接打分
    NjustSync.java          课表 / 考试 / 成绩的读取流程
    NjustSyncService.java   后台同步服务（前台通知 + 直接落盘）
    SchoolStore.java        把同步结果写进本机设置
    ScheduleHtmlParser.java 课表页面解析（周课表网格 + 课程列表）
    ExamHtmlParser.java     考试安排页面解析
    GradeHtmlParser.java    成绩页面解析
    HtmlTables.java         表格矩阵还原（考试 / 成绩共用）
    ScheduleJson.java       课表 JSON 导入导出
    Course.java             课程模型
    Exam.java               考试模型
    Grade.java              成绩模型
    GradeBook.java          分学期统计和历史成绩归并
    CourseData.java         内置课表数据
    Prefs.java              本地设置
build.sh                    一键构建
```

## 修改与重新构建

改内置课表：编辑 `app/java/com/sol/coursetable/CourseData.java` 里的 `create()`，周次用 `new int[][]{{起,止}, ...}`。

构建：

```bash
./build.sh
# 输出 build/CourseTable.apk 和项目根目录的 南理课研所-v<版本号>.apk
```

脚本会自动找 Android SDK（`ANDROID_SDK` / `ANDROID_HOME` / `~/Library/Android/sdk`）和 JDK。
macOS 和 x86_64 Linux 直接跑原生 aapt2；Linux aarch64 会用 qemu 跑 x86_64 的 aapt2 / zipalign。

依赖：JDK 17+、Android build-tools（aapt2 / d8 / zipalign / apksigner）、API 34 或更高版本的 `android.jar`；
Linux aarch64 还需要 `qemu-user-static` 和 x86_64 glibc。

构建导出前会运行 `tests/CheckRelease.java`，检查账号和密码的默认值，并扫描 APK 应用代码与资源中的长数字和常见密钥标记。


全新克隆默认在本机生成独立开发签名，依赖 OpenSSL。开发签名无法覆盖正式版，测试请使用模拟器或独立设备。开发签名和发布签名均不随源码分发。

## 测试与发布

- `./tests/check-update.sh` 用 JVM 测试版本解析、下载跳转、成绩解析、学期归并和均分计算。首次下载的 org.json 测试依赖会校验 SHA-256。
- 维护者在本机保管 `.local/release.p12` 和 `.local/release.pass`。请勿提交这些文件。
- 发布前递增 `app/AndroidManifest.xml` 中的三段式版本名和 versionCode，修改 `release-notes.txt`，并在 main 分支提交改动。
- 在已安装 Python 3 并登录 GitHub CLI 的签名机执行 `./release.sh`。脚本校验仓库、工作区、版本、测试和签名，推送源码与标签，自动创建同一仓库的 GitHub Release，上传 `NJKYS-版本名-版本号.apk` 、`SHA256SUMS` 和 `update.json`。自 2.1.1 起优先读取发布附件中的更新清单，失败时再查询 GitHub API。更新检查依赖该命名格式。
