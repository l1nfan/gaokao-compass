# 高考志愿辅助填报系统缺陷扫描

> 这是修复前的扫描记录。文中的代码行号和测试情况对应 12 月 12 日的项目版本。最新结果见 [修复与回归记录](FYP-regression.md)。

2026 年 12 月 12 日 · 本地工作区 `D:/Dev/FYP` · `main` / `4fc4e74` 及现有未提交改动

共 20 项，其中 8 项优先处理，10 项影响部分流程，2 项影响显示或便利性。优先级按用户影响和出错后能否自行恢复判断。扫描未改动仓库文件或业务数据。

**修复顺序建议**　对外联调前先处理第 1、8、9 项的演示配置与数据发送范围。填报流程先修第 2–5 项，确保用户输入、推荐、方案、提交和导出使用同一份成绩与有效的概率。随后处理第 6–7 项的错表和错位次。

## 验证范围

| 检查 | 结果 |
| --- | --- |
| 后端 | 临时源码副本运行 `mvn -o -B -ntp test`。父工程和 5 个子模块构建成功，未发现 Java 单元测试。 |
| 前端 | `npm run build` 输出到临时目录，构建通过。Element Plus 与 ECharts 分包超过 Vite 默认警告阈值。 |
| 现有验收脚本 | `test_gd2026.py` 原样运行，10 项通过。模块 4、5 在内存中跳过登录，使用游客身份执行公共查询断言，分别 27、21 项通过。 |
| 接口与数据 | 使用已运行的本机网关和本地 MySQL 只读查询。数字反映本地数据和模型，未核实外部招生数据来源。 |
| 隔离验证 | 使用临时编译的 Java 服务、模拟档案和 MyBatis-Plus 生成的 SQL，另以 Vue 组件脚本搭配真实只读接口或模拟请求验证状态变化。没有在浏览器中完成端到端提交。 |
| 未执行 | 未写入真实方案或用户资料，未注册、重置密码、发送邮件、访问外部 AI、运行并发压测或执行导入重建。代码项仍需在独立测试环境验证。 |

每一项标明证据来源。“隔离”表示运行实际业务代码并替换外部依赖。“代码”表示静态检查。文件链接指向本机扫描时的工作区。

## P1　优先处理（8 项）

### 1. 对外联调时，手机号找回仍可处于演示模式

**代码**　真实邮箱开关只控制邮件。手机号找回的配置仍写死为 `true`，重启脚本转发的 `CAPTCHA_MOCK` 没有绑定到该属性。该分支会返回演示验证码，关闭演示分支后也没有实际发送短信的实现。

**修复与回归**　对外环境先禁用未接入真实通道的手机号找回，演示功能仅在本地显式开启。验收应确认对外环境不会返回验证码，未配置通道时也不提示发送成功。

[application.yml 第 49 行](../fyp-server/user-service/src/main/resources/application.yml#L49) · [restart-service.ps1 第 77 行](../fyp-server/restart-service.ps1#L77) · [AuthService.java 第 295 行](../fyp-server/user-service/src/main/java/com/linfan/gaokao/user/service/AuthService.java#L295) · [LoginView.vue 第 217 行](../fyp-web/src/views/LoginView.vue#L217)

### 2. 未保存的修改会在确认提交时丢失

**隔离**　对含志愿的 600 分草稿把分数改成 500，依次点击重新评估和确认提交。组件只调用了重评与提交，没有更新草稿。只读表单仍显示 500 分、181455 位，模拟服务保存的却是 600 分、30891 位。直接确认也有相同问题。

**修复与回归**　提交和重评之前先校验并保存修改，或在存在未保存修改时禁用操作。保存失败必须中断，成功后按服务端结果回填表单。

[VolunteerView.vue 第 242 行](../fyp-web/src/views/VolunteerView.vue#L242) · [VolunteerView.vue 第 417 行](../fyp-web/src/views/VolunteerView.vue#L417) · [VolunteerView.vue 第 451 行](../fyp-web/src/views/VolunteerView.vue#L451) · [VolunteerPlanService.java 第 178 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L178)

### 3. 换成无历史数据的专业后仍会保留旧概率

**隔离**　把原来概率 92%、分档为保的志愿换成没有历史数据的专业。评估方法将三个字段都置空，但实测 MyBatis-Plus 生成的 SQL 只更新院校和专业，跳过了 `probability`、`bucket` 和 `predicted_rank`。旧值会继续参与风险统计。

**修复与回归**　针对评估字段显式更新空值。回归测试要重新读库，核对详情、分档、导出均为待评估。

[VolunteerPlanService.java 第 229 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L229) · [VolunteerPlanService.java 第 469 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L469) · [VolunteerPlanService.java 第 481 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L481) · [VolunteerItem.java 第 27 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/entity/VolunteerItem.java#L27)

### 4. 新分数会与档案中的旧位次混用

**接口＋隔离**　广东 2026 物理类只传 500 分，实际接口换算为 181455 位。若同时传旧位次 30000，接口接受这组矛盾数据。模拟档案中保存 600 分、30000 位后，即便请求只传 500 分，推荐服务也会补入旧位次。换省或换科类时同样可能发生。

**修复与回归**　按本次请求的省份、年份和科类成对处理分数与位次。仅传一项时重新换算，同时传两项时校验同分区间。只在本次未指定成绩且范围一致时使用档案。

[RecommendationService.java 第 69 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/RecommendationService.java#L69) · [RecommendationService.java 第 90 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/RecommendationService.java#L90) · [RecommendView.vue 第 65 行](../fyp-web/src/views/RecommendView.vue#L65) · [RecommendView.vue 第 439 行](../fyp-web/src/views/RecommendView.vue#L439)

### 5. 方案保存会覆盖同分段内的精确位次

**接口＋隔离**　广东 2026 物理类 600 分对应 29982–30891 位。输入 30000 位后，前端反推 600 分，后端归一化方法又把位次改成 30891。用这两个位次分别请求深圳大学行政管理，返回值从 70.4%（保）变为 58.0%（稳）。这里比较的是本地模型输出。

**修复与回归**　记录由用户输入的是分数还是位次。精确位次落在该分数区间时保留它，仅在缺少位次时使用累计人数。回归时比对推荐、保存和重新评估。

[VolunteerView.vue 第 331 行](../fyp-web/src/views/VolunteerView.vue#L331) · [VolunteerPlanService.java 第 288 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L288) · [RankConverter.java 第 31 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/RankConverter.java#L31)

### 6. 一分一段表会在新省份标题下显示旧省份数据

**组件＋接口**　先选广东 2026 物理类，再切换北京。北京 2026 没有科类选项，表头已变，表格仍保留广东 1200 条记录。再选北京 2025，已有综合科类，但旧表格仍保留。原因是空科类提前返回且未清理旧记录，空选项恢复时也没有重新选择。

**修复与回归**　在切换时立即清空记录和总数并使旧请求失效。无可用科类时展示空状态，恢复后选取有效科类再请求。

[RankingView.vue 第 81 行](../fyp-web/src/views/RankingView.vue#L81) · [RankingView.vue 第 168 行](../fyp-web/src/views/RankingView.vue#L168) · [RankingView.vue 第 189 行](../fyp-web/src/views/RankingView.vue#L189) · [RankingView.vue 第 216 行](../fyp-web/src/views/RankingView.vue#L216)

### 7. 新疆最高分段被跳过

**接口＋只读查询**　新疆 2025 理科 700 分返回 669 分、10–14 位，原表中 670~750 分对应 1–9 位。文科 700 分返回 636 分、2–5 位，原表 641~750 分对应第 1 位。导入器仅按短横线拆分，两个波浪号区间的 `score_value` 均为空，被查询条件排除。

**修复与回归**　兼容不同分隔符，修复已有两条记录的区间下限，并检查双向换算和推荐共用的数据。

[import_data.py 第 194 行](../scripts/import_data.py#L194) · [ScoreRankingMapper.java 第 127 行](../fyp-server/data-service/src/main/java/com/linfan/gaokao/data/mapper/ScoreRankingMapper.java#L127) · [ProbabilityDataMapper.java 第 27 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/mapper/ProbabilityDataMapper.java#L27)

### 8. AI 输入原文的发送范围超出页面提示

**代码**　页面承诺不发送姓名和手机号。启用 AI 后，需求解析直接把自由输入的原文拼进模型请求。若用户在描述中写了联系方式，这些内容也会被发送。本次未调用第三方服务。

**修复与回归**　发送前做本地识别和脱敏，提示用户会发送哪些内容，测试时用模拟客户端检查最终请求。

[RecommendView.vue 第 28 行](../fyp-web/src/views/RecommendView.vue#L28) · [RecommendView.vue 第 495 行](../fyp-web/src/views/RecommendView.vue#L495) · [AiService.java 第 98 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/ai/AiService.java#L98) · [AiService.java 第 113 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/ai/AiService.java#L113) · [DeepSeekClient.java 第 76 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/ai/DeepSeekClient.java#L76)

## P2　影响部分流程（10 项）

### 9. 公开分享响应包含页面未展示的志愿项备注

**代码**　公开分享直接复用评估对象，其 `items` 是完整志愿项实体，包含自由填写的 `remark`。分享页面未展示备注，但响应中仍会包含其内容。该项针对志愿项备注。

**修复与回归**　使用专门的分享返回对象，只保留公开展示的字段。用含测试备注的合成方案验证序列化结果。

[VolunteerPlanService.java 第 361 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L361) · [VolunteerPlanService.java 第 673 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L673) · [VolunteerItem.java 第 33 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/entity/VolunteerItem.java#L33) · [ShareView.vue 第 58 行](../fyp-web/src/views/ShareView.vue#L58)

### 10. 清空档案数字字段后刷新会恢复旧值

**隔离**　考生档案服务把空值写入内存对象后直接返回该对象。模拟将已有位次清空时，实际生成的更新 SQL 没有 `rank_no`。相同策略也影响清空分数和学费上限。

**修复与回归**　明确区分未提交与主动清空，对允许清空的字段显式赋空。保存后重新读库断言。

[StudentView.vue 第 220 行](../fyp-web/src/views/StudentView.vue#L220) · [ProfileService.java 第 70 行](../fyp-server/user-service/src/main/java/com/linfan/gaokao/user/service/ProfileService.java#L70) · [ProfileService.java 第 82 行](../fyp-server/user-service/src/main/java/com/linfan/gaokao/user/service/ProfileService.java#L82) · [StudentProfile.java 第 26 行](../fyp-server/user-service/src/main/java/com/linfan/gaokao/user/entity/StudentProfile.java#L26)

### 11. 海南超过 750 分的有效记录被拒绝

**接口＋只读查询**　海南 2024 综合第 1 位可反查 900 分，但正向查询 800 分会报超出 750 分。前端、档案和志愿方案也设置了 750 分上限，AI 解析会截断高分。

**修复与回归**　按省份及年份统一分数范围，针对海南 800、900 分和广东普通分数分别回归。

[RankingService.java 第 70 行](../fyp-server/data-service/src/main/java/com/linfan/gaokao/data/service/RankingService.java#L70) · [ProfileUpdateRequest.java 第 24 行](../fyp-server/user-service/src/main/java/com/linfan/gaokao/user/dto/ProfileUpdateRequest.java#L24) · [PlanRequest.java 第 22 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/dto/PlanRequest.java#L22) · [RankingView.vue 第 40 行](../fyp-web/src/views/RankingView.vue#L40) · [AiService.java 第 586 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/ai/AiService.java#L586)

### 12. 广东 2026 专业录取记录无法从年份筛选器选到

**接口＋只读查询**　本地广东 2026 专业录取明细有物理类 105 条、历史类 40 条。按年份直查有结果，但 `score_filter_options` 仅到 2025 年。深圳大学增量导入脚本只更新明细，未同步选项。

**修复与回归**　增量导入时同步该省份年份的筛选选项，验证下拉可选 2026，且科类计数与明细相符。扫描期间未重建任何表。

[import_2026_major_szu.py 第 128 行](../scripts/import_2026_major_szu.py#L128) · [refresh_filter_options.py 第 75 行](../scripts/refresh_filter_options.py#L75) · [MajorAdmissionScoreMapper.java 第 124 行](../fyp-server/data-service/src/main/java/com/linfan/gaokao/data/mapper/MajorAdmissionScoreMapper.java#L124) · [ScoreSearchView.vue 第 194 行](../fyp-web/src/views/ScoreSearchView.vue#L194)

### 13. 录取与专业检索切省后沿用无效科类

**组件＋接口**　从默认广东物理类切换到北京 2025。录取检索显示全部科类却查到 0 条，清空条件重查有 4534 条。专业检索保留不在选项中的物理类，查到 0 条，清空后有 821 条。两处都在选项更新完成前请求列表。

**修复与回归**　先加载并校验科类、批次及选科选项，再用相同条件请求列表。切换较快时丢弃旧响应。

[ScoreSearchView.vue 第 189 行](../fyp-web/src/views/ScoreSearchView.vue#L189) · [ScoreSearchView.vue 第 204 行](../fyp-web/src/views/ScoreSearchView.vue#L204) · [MajorListView.vue 第 146 行](../fyp-web/src/views/MajorListView.vue#L146) · [MajorListView.vue 第 154 行](../fyp-web/src/views/MajorListView.vue#L154)

### 14. 推荐卡片、AI 解读和新方案会使用不同的成绩

**隔离**　生成 600 分的推荐后把表单改成 500 分，不重新生成。原卡片仍显示 600 分结果，点击解读和加入新方案均使用了 500 分。模拟调用记录验证了两个请求。

**修复与回归**　为每次成功推荐保留条件快照。修改条件后提示重新生成，或明确沿用原快照进行解读和创建方案。

[RecommendView.vue 第 528 行](../fyp-web/src/views/RecommendView.vue#L528) · [RecommendView.vue 第 557 行](../fyp-web/src/views/RecommendView.vue#L557) · [RecommendView.vue 第 599 行](../fyp-web/src/views/RecommendView.vue#L599)

### 15. 较早的 AI 体检结果会显示在另一份方案下

**隔离**　启动方案 101 的模拟体检，在请求返回前切到 102。延迟返回后，当前评估为 102，体检摘要来自 101。切换时清空变量无法阻止旧请求写回。

**修复与回归**　给评估与体检请求绑定方案 ID 和请求序号，只有最新且仍匹配的响应才能更新界面。

[PlanManageView.vue 第 9 行](../fyp-web/src/views/PlanManageView.vue#L9) · [PlanManageView.vue 第 384 行](../fyp-web/src/views/PlanManageView.vue#L384) · [PlanManageView.vue 第 413 行](../fyp-web/src/views/PlanManageView.vue#L413)

### 16. 登录失效后页面仍视为已登录

**代码**　登录状态仅判断本地是否有令牌。HTTP 401 和业务码 401 都没有清理本地状态，直接进入登录页仍会被路由守卫重定向，用户需要先手动退出。

**修复与回归**　统一处理过期状态，清空 Pinia 和本地持久化数据，保留原页面路径，避免重复跳转。

[auth.js 第 12 行](../fyp-web/src/stores/auth.js#L12) · [http.js 第 18 行](../fyp-web/src/api/http.js#L18) · [index.js 第 128 行](../fyp-web/src/router/index.js#L128)

### 17. 方案多步更新失败时可能留下部分改动

**代码**　保存时先改方案再逐项改概率，排序、删除、复制也分多次写表。服务方法未声明事务。中途写入异常可能留下新成绩与旧概率并存、部分排序或副本缺项。本次未对真实数据库注入故障。

**修复与回归**　为每个完整写操作设置事务边界。在隔离数据库模拟第二条写入失败，检查方案和明细一起回滚。

[VolunteerPlanService.java 第 159 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L159) · [VolunteerPlanService.java 第 171 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L171) · [VolunteerPlanService.java 第 264 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L264) · [VolunteerPlanService.java 第 403 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/VolunteerPlanService.java#L403)

### 18. 按 README 在新环境初始化存在缺口

**代码**　步骤从创建空数据库直接进入导入，缺少基础表与业务表初始化。导入脚本固定读取 `D:/Dev/FYP/gaokao`，且与专业统计脚本一样仅从进程环境读取数据库密码。只填写说明中的 `.env` 无法供这两个脚本直接使用。

**修复与回归**　给空库提供完整初始化入口，统一路径与配置读取。区分新库初始化和旧库迁移，现有建表脚本含删表语句，不能直接用于已有业务库。

[README.md 第 44 行](../README.md#L44) · [import_data.py 第 23 行](../scripts/import_data.py#L23) · [import_data.py 第 225 行](../scripts/import_data.py#L225) · [refresh_major_stats.py 第 24 行](../scripts/refresh_major_stats.py#L24) · [schema.sql 第 18 行](../db/schema.sql#L18) · [schema_biz.sql 第 12 行](../db/schema_biz.sql#L12)

## P3　显示与便利性（2 项）

### 19. 推荐卡片缺少 985 和 211 标签

**接口＋代码**　勾选 985 时，山东大学、吉林大学等结果中的 `is985` 和 `is211` 为 JSON 布尔值 `true`。模板使用 `=== 1`，因此标签不会显示。筛选本身仍可用。

**修复与回归**　统一为布尔值或数字，增加卡片渲染测试。

[RecommendView.vue 第 176 行](../fyp-web/src/views/RecommendView.vue#L176) · [RecommendationService.java 第 248 行](../fyp-server/recommend-service/src/main/java/com/linfan/gaokao/recommend/service/RecommendationService.java#L248)

### 20. 2026 方案手动添加志愿时专业联想为空

**接口＋代码**　广东物理类搜索“计算机”，2025 招生计划有 6 个匹配专业，2026 暂无招生计划。志愿表的筛选器已回退至 2025，专业搜索仍传 2026。仍可手动输入。

**修复与回归**　复用专业联想的年份回退逻辑，标明数据参考年份，保留方案的原始年份。

[VolunteerView.vue 第 387 行](../fyp-web/src/views/VolunteerView.vue#L387) · [VolunteerView.vue 第 492 行](../fyp-web/src/views/VolunteerView.vue#L492) · [RecommendView.vue 第 342 行](../fyp-web/src/views/RecommendView.vue#L342)
