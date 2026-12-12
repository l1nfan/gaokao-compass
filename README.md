# 高考志愿罗盘

高考志愿罗盘帮助考生和家长查询院校与专业、换算分数与位次，并结合历年录取数据和当年招生计划比较不同志愿方案的风险。

[功能概览](#功能概览) · [数据范围](#数据范围) · [本地运行](#本地运行) · [邮箱登录与演示账号](#邮箱登录与演示账号) · [AI 志愿助手](#ai-志愿助手) · [项目结构](#项目结构) · [测试与构建](#测试与构建)

> **本系统仅用于模拟填报。** 确认后，方案会在系统内锁定，不会提交到省级招生考试机构。录取概率根据历史数据估算，正式填报前请核对当年招生计划、院校招生章程和省级招生考试机构公告。

## 功能概览

| 使用场景 | 可以做什么 |
| --- | --- |
| 查院校与专业 | 按省份、年份、科类和批次检索招生计划、院校投档线和专业录取分数，查看选科要求与学费。 |
| 查分数与位次 | 在「一分一段」查看分数段人数、累计人数和批次控制线，换算分数与位次。 |
| 生成推荐 | 输入分数或位次，结合选科、意向地区、专业和学费上限筛选。结果按「冲、稳、保」分档，并标明待评估项。 |
| 模拟填报 | 将推荐加入志愿表，拖拽排序、保存草稿、复制或重命名方案。只有考生本人可以模拟确认，确认后可复制成新草稿继续调整。 |
| 比较方案 | 查看风险等级、评估覆盖率和各志愿的录取概率，对比方案，导出 CSV 或 PDF。缺少数据的志愿不计入平均概率。 |
| 家长协作 | 家长用邀请码绑定考生后，可为该考生生成推荐、编辑自己的草稿，也可只读查看和导出考生的方案。 |
| 后台管理 | 管理员可查看数据统计、趋势和导入状态，管理用户、公告及模型参数，并检查服务状态。 |

### 查看推荐依据、模拟分数与优化方案

- 在「智能推荐」生成结果，点击每个项目的「推荐依据」可查看历年位次、线差、模型权重及分档原因。「分数变化模拟器」可按 1、5、10 分对比位次、分档总数和目标专业的变化，应用模拟分数只更新本页推荐。
- 在「方案评估」选择自己的方案，点击「一键优化」查看排序、院校分布和补充建议。确认后生成独立草稿，原方案保持不变。
- 管理员在「管理后台 → 模型对照」选择省份、年份、科类和抽样数，运行同样本实验，查看 7 种方法的表现和概率校准图。实验不会改动线上参数。

详见[四项功能的测试报告、实测截图和复测步骤](docs/FYP-guidance-tests.md)。

游客可以直接查询公开数据和生成推荐。保存方案需要登录。方案所有者可生成 8 位分享码，持码人可通过 `/share/{code}` 只读查看方案。分享码有效期为 30 天，所有者可提前撤销。分享页面会展示方案名和成绩，请妥善保管链接。

## 数据范围

历史归档覆盖 **2022–2025 年**。补录后的本机库约有 329 万条招生计划、252 万条专业记录、53.9 万条院校投档记录和 11.5 万条一分一段记录。西藏暂无可核验的一分一段表。

**广东 2026 年收录普通类一分一段、9,402 个首次投档组、7 所高校的 868 条分专业计划和 3 所高校的 387 条专业录取记录。** 新疆和西藏另有 2022–2026 年分类控制线。各批次覆盖、数据来源、缺口清单及回测见[数据核验与更新](docs/数据核验与更新.md)。

推荐按目标年份的计划核对专业组、批次、招生类型、选科要求和专项条件。当年计划部分收录时，历史参考单独展示。当年计划缺失时，模拟结果会标明仅供历史参考。投档、录取和同分位次推算在查询页分别标注。

方案评估结合覆盖率、志愿梯度和集中度提示风险。**评估覆盖率**表示已有评估结果的志愿占比。例如，10 个志愿中有 8 个可评估，覆盖率就是 80%，整套方案的录取概率不能由此推断。回测只检验模拟位次是否达到历史录取门槛。

可在 `sys_config` 表中通过 `model.aggregate.strategy` 选择同组历史录取记录的门槛计算方式，支持 `EASIEST`（默认）、`HARDEST` 和 `MEDIAN`。

## 本地运行

以下命令在仓库根目录的 Windows PowerShell 中执行。准备 JDK 17 或更高版本、Maven、Node.js（推荐 22）、Python 3.10+、MySQL 8 和 Redis。

### 1. 安装依赖并配置环境

```powershell
npm ci --prefix fyp-web
python -m pip install "pymysql[rsa]" pandas pyarrow
if (-not (Test-Path fyp-server/.env)) {
    Copy-Item fyp-server/.env.example fyp-server/.env
}
```

启动 MySQL 和 Redis，参照 [环境变量示例](fyp-server/.env.example) 编辑 `fyp-server/.env`。启动脚本和数据脚本优先使用进程中已设置的同名环境变量。运行数据库命令前请核对目标主机和库名。

| 配置 | 说明 |
| --- | --- |
| `MYSQL_HOST`、`MYSQL_PORT`、`MYSQL_DB`、`MYSQL_USER`、`MYSQL_PASSWORD` | 默认连接本机 3306 端口的 `gaokao` 库，按实际情况填写账号和密码。 |
| `REDIS_HOST`、`REDIS_PORT` | 默认连接 `127.0.0.1:6379`。 |
| `INTERNAL_TOKEN`、`JWT_SECRET` | 网关与业务服务使用相同的内部令牌。生产环境为这两项分别设置不同的随机值，每项至少 32 字节。 |
| `ADMIN_INIT_EMAIL`、`ADMIN_INIT_PASSWORD` | 首次创建管理员时使用。首次部署请使用自己的邮箱和至少 12 位的独立密码。 |
| `DEEPSEEK_API_KEY` | 不使用 AI 时清空示例中的占位值，前端会隐藏 AI 入口。 |

原始数据集、数据库备份、`.env`、构建产物和本机临时文件不纳入 Git。

### 2. 准备数据库

**新建数据库**

使用以下命令初始化表结构和系统参数。脚本会创建不存在的数据库，发现库中已有表时会停止。

```powershell
python -X utf8 scripts/init_database.py
```

将 Arrow 数据集放在仓库的 `gaokao/` 目录，或用 `GAOKAO_DATA_DIR` 指定数据根目录。确认 MySQL 支持 `LOAD DATA LOCAL INFILE` 后执行导入。

```powershell
python -X utf8 scripts/import_data.py
```

导入脚本跳过已有数据的明细表，对招生计划去重，并在同一事务中按导入内容更新专业统计、筛选选项、数据覆盖记录和版本。只导入部分数据时可用 `--only` 指定类型，例如 `--only university,ranking`。

**使用已有数据库**

若已具备当前表结构和数据，可直接启动。升级旧版本时，先预览缺失的字段和表。

```powershell
python -X utf8 scripts/migrate_service_upgrade.py
```

核对预览并备份后，给上面的命令加 `--apply` 执行升级，补齐数据版本和覆盖记录。只有确认历史全量包和广东增补数据与项目一致时才加 `--original-dataset`。使用自备数据时省略该选项，未核验的覆盖范围会标记为未知。

> **请勿在已有库直接执行 `db/schema.sql` 或 `db/schema_biz.sql`，两者都包含删表语句。**

<details>
<summary>数据清洗、广东增补与筛选项维护</summary>

- 项目原始的 2022–2025 年一分一段数据可先运行 `python -X utf8 scripts/clean_score_ranking.py` 预览。确认校验通过后，加 `--apply --skip-api` 去重、校正累计人数并保留原表和数据副本。脚本含原始数据集专用校验，建议在导入广东增补数据前执行。
- 广东增补需安装 `pypdfium2 pdfplumber xlrd lxml`。请按[增量更新顺序](docs/数据核验与更新.md#增量更新顺序)处理省份校正、原件核验、分组人数和分专业数据。已有库可直接执行 `python -X utf8 scripts/audit_admissions.py` 生成缺口 CSV，默认不写库。
- 用 `python -X utf8 scripts/repair_ranking_filters.py` 预览缺失的分数段下限和广东 2026 年录取筛选选项，确认后加 `--apply` 修复。
- 如需单独重建专业统计或筛选选项，可分别运行 `python scripts/refresh_major_stats.py` 和 `python scripts/refresh_filter_options.py`。

</details>

### 3. 启动并体验

以下命令启动网关、四个业务服务和 Vite 前端，其中数据服务运行两个实例。首次使用 Nacos 服务发现且未设置 `NACOS_ADDR` 时，[启动脚本](scripts/start-dev.ps1) 会下载并校验 Nacos，再启动带身份认证的本地注册中心。

```powershell
powershell -ExecutionPolicy Bypass -File scripts/start-dev.ps1 -Nacos -SecondData
```

- **单实例**运行时省略 `-SecondData`。保留该参数时，第二个数据服务实例监听 8182 端口。
- **静态路由**适合不使用注册中心的本地环境。省略 `-Nacos` 和 `-SecondData`，并确保 `SPRING_PROFILES_ACTIVE` 未启用 `nacos`。
- **重启服务**时在命令末尾加 `-Restart`，适用于切换注册模式或更新后端配置。单个模块可用 [restart-service.ps1](fyp-server/restart-service.ps1) 重启。升级到新版会话格式后请重新登录。

打开 [高考志愿罗盘](http://127.0.0.1:5173/)。已导入历史全量数据时，可以游客身份进入「智能推荐」，选择广东、2025 年、物理类，填入分数或位次，点击「生成推荐」。如页面无法加载数据，可先查看 [网关健康状态](http://127.0.0.1:8080/actuator/health)，再按 [微服务运行与验收](docs/cloud-verification.md) 核对服务注册和路由。

## 邮箱登录与演示账号

考生、家长和管理员均使用邮箱和密码登录。用户服务仅在库中没有管理员时创建初始管理员。新库需另行注册考生和家长，注册时选择角色并填写邮箱、验证码和密码。系统自动生成展示用户名，登录后可在顶部导航中修改。用户名需唯一，可用 2–20 个汉字、英文字母、数字或下划线。改名不影响登录邮箱、密码和当前会话。

### 注册与找回密码

默认关闭邮件和模拟验证码。如需真实发信，在 `fyp-server/.env` 中配置 QQ 邮箱 SMTP，保存后重启 `user-service`。

```dotenv
MAIL_ENABLED=true
CAPTCHA_MOCK=false
MAIL_HOST=smtp.qq.com
MAIL_PORT=465
MAIL_USERNAME=你的QQ邮箱@qq.com
MAIL_AUTH_CODE=你的QQ邮箱SMTP授权码
MAIL_FROM=你的QQ邮箱@qq.com
```

`MAIL_AUTH_CODE` 使用邮箱开启 SMTP 后生成的授权码。注册和找回密码均使用 6 位邮箱验证码。找回密码接口 `POST /api/user/auth/reset-password` 接收 `email`、`code` 和 `newPassword`。

仅在本机隔离测试时，可同时设置 `SPRING_PROFILES_ACTIVE=local`、`CAPTCHA_MOCK=true` 和 `MAIL_ENABLED=false` 模拟发码。此模式要求仅启用 `local` 配置，启动时请省略 `-Nacos` 和 `-SecondData`。对外联调请使用真实邮箱。

### 本机演示库

以下是测试脚本使用的样例凭据，实际密码以演示库为准。示例邮箱无法接收真实验证码。

| 角色 | 登录邮箱 | 演示密码 |
|---|---|---|
| 考生 | `stu001@example.com` | `654321` |
| 家长 | `par001@example.com` / `par002@example.com` | `123456` |
| 管理员 | `admin@example.com` | `admin123` |

旧库中已绑定真实邮箱的用户继续使用原邮箱登录。缺失邮箱的真实用户需核实归属后按用户 ID 补齐。旧版 `sys_user.phone` 列的清理独立于增量升级，迁移到邮箱登录后应先备份并确认不再需要该列。

仅在本机演示库中，可运行 `python -X utf8 scripts/migrate_demo_emails.py` 预览空邮箱和旧版 `@example.invalid` 地址的迁移结果，核对后加 `--apply` 写入。演示邮箱按迁移时的用户名生成，之后改名不会改变邮箱。

## AI 志愿助手

如需启用 DeepSeek 或其他兼容 OpenAI 接口的模型服务，在 `fyp-server/.env` 中填写 `DEEPSEEK_API_KEY`，按需设置 `AI_BASE_URL`（默认 `https://api.deepseek.com/v1`）和 `AI_MODEL`（默认 `deepseek-chat`），然后重启 `recommend-service`。

- 在「智能推荐」用一句话描述需求，确认解析出的筛选条件后生成推荐，也可以让 AI 解读本次结果。
- 在「方案评估」使用「AI 体检」查看风险提示和调整建议。AI 不修改方案，位次和概率由推荐服务计算。

使用这些功能时，系统会按用途向模型服务发送需求描述、筛选条件、成绩、偏好或志愿摘要。后端会尝试遮蔽常见个人信息，但无法识别所有自由文本，请勿输入真实姓名、联系方式或证件号码。

## 项目结构

前端使用 Vue 3、Vite 6、Element Plus、Pinia、Vue Router 和 ECharts。后端基于 Java 17、Spring Boot 3.4、Spring Cloud Gateway、Spring Security 和 MyBatis-Plus，使用 MySQL 8 存储业务数据，Redis 管理登录状态、验证码和限流计数。启用 Nacos 后，网关通过 Spring Cloud LoadBalancer 在服务实例间分发请求。

| 模块 | 默认端口 | 职责 |
| --- | ---: | --- |
| [fyp-web](fyp-web/) | 5173 | 前端页面，开发环境将 API 请求转发至网关 |
| [gaokao-gateway](fyp-server/gaokao-gateway/) | 8080 | 统一路由、JWT 鉴权与限流 |
| [user-service](fyp-server/user-service/) | 8081 | 邮箱登录、考生档案、家长绑定、用户管理 |
| [data-service](fyp-server/data-service/) | 8082 | 院校、专业、录取数据、一分一段、数据覆盖范围和公共查询缓存 |
| [recommend-service](fyp-server/recommend-service/) | 8083 | 推荐、概率评估、志愿方案、AI 助手和 PDFBox 导出 |
| [analysis-service](fyp-server/analysis-service/) | 8084 | 数据统计、趋势分析、数据覆盖与导入状态、参数配置、公告和专业统计重建 |

后端共用代码位于 [gaokao-common](fyp-server/gaokao-common/)。[db](db/) 存放表结构和初始化参数，[scripts](scripts/) 存放启动、数据维护与验收脚本，[docs](docs/) 存放项目说明和测试记录。

## 测试与构建

### 本地回归测试

以下测试无需启动后端。Playwright 会在 15173 端口启动测试前端并模拟 API 响应。Windows 默认使用 Edge，其他平台可先在 `fyp-web/` 下执行 `npx playwright install chromium`。

```powershell
mvn -f fyp-server/pom.xml test
python -X utf8 scripts/test_data_repairs.py -v
npm --prefix fyp-web test
```

### 集成验收

集成脚本依赖已启动的服务、历史数据和演示账号，部分脚本会提交方案、修改档案或更新系统参数。请在独立测试环境执行。涉及临时注册的测试需在用户服务和测试进程中同时启用本地模拟发码。

模块 4–10、广东数据和模型策略测试可通过 `BASE_URL` 指向独立网关。`test_ai.py` 和 `ui_smoke.mjs` 使用本机 8080 端口，请在运行前核对地址。

测试脚本可通过 `DEMO_STUDENT_EMAIL`、`DEMO_PARENT_EMAIL`、`DEMO_OTHER_PARENT_EMAIL`、`DEMO_ADMIN_EMAIL` 及各自对应的 `_PASSWORD` 环境变量覆盖样例凭据。

<details>
<summary>接口与浏览器验收命令</summary>

```powershell
python scripts/test_module4.py
python scripts/test_module5.py
python scripts/test_module6.py
python scripts/test_module7.py
python scripts/test_module8.py
python scripts/test_module9.py
python scripts/test_module10.py
python scripts/test_gd2026.py
python scripts/test_model_strategies.py
python scripts/test_ai.py
node scripts/ui_smoke.mjs
```

未配置 AI 密钥时，`test_ai.py` 会跳过 AI 验收。`ui_smoke.mjs` 依赖运行中的开发前端和本机 Edge。

</details>

### 生产构建

```powershell
powershell -ExecutionPolicy Bypass -File scripts/build-prod.ps1
```

构建脚本跳过后端测试，在各服务模块的 `target/` 下生成 JAR，并将前端构建到 `fyp-web/dist/`。部署时将 `/api/` 请求转发至网关。

更多资料见 [项目说明](docs/项目说明.md)、[微服务运行与验收](docs/cloud-verification.md)、[回归记录](docs/FYP-regression.md) 和 [JMeter 测试报告](docs/jmeter_report.md)。

## 许可证

本项目采用 [MIT 许可证](LICENSE)。
