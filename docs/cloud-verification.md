# 微服务运行与验收

## 从已有版本升级

先备份数据库，确认 `fyp-server/.env` 的 MySQL 实例和库名。下面的命令从仓库根目录执行。第一次只预览，第二次才会执行。确认用过项目的 2022–2025 全量包及对应广东增补数据时才带 `--original-dataset`。自备数据请省略该选项。

```powershell
python -X utf8 scripts/migrate_service_upgrade.py
python -X utf8 scripts/migrate_service_upgrade.py --apply --original-dataset
powershell -ExecutionPolicy Bypass -File scripts/start-dev.ps1 -Nacos -SecondData -Restart
```

迁移为旧用户表、志愿表补字段，新增 `dataset_coverage` 和 `data.version`。它不改原密码、方案内容或录取明细。MySQL 的结构变更会隐式提交。中途失败可以重跑，已经添加的列会跳过。覆盖回填会读取招生和录取明细，请避开导入作业。旧客户端第一次使用新网关需要重新登录。

新库使用 [README 的初始化流程](../README.md#本地运行)。首次运行后访问 [前端](http://127.0.0.1:5173/)。启动脚本在切换服务前先编译，并将各个实例的运行副本和日志放在 `.workbuddy/tmp/services/服务名-端口`。`-Restart` 仅用于明确重启当前工作区匹配端口上的实例。切换分支或其他项目占用了端口时，先检查归属。

## 注册发现和路由

| 访问路径 | 目标服务 | 本地端口 | 负责的数据 |
|---|---|---|---|
| `/api/user/**` | user-service | 8081 | 账号、会话、档案、家长授权 |
| `/api/data/admin/**`、`/api/data/notice`、`/api/analysis/ping` | analysis-service | 8084 | 趋势统计、配置验证与更新、公告和统计重建 |
| `/api/data/**` 其余请求 | data-service | 8082、8182 | 院校、专业、投档、分段、筛选与覆盖信息 |
| `/api/recommend/**` | recommend-service | 8083 | 推荐、回测、模拟填报、评估、对比与分享 |

前端只请求网关 8080。启用 `nacos` 环境后网关按 `lb://服务名` 查找实例，Spring Cloud LoadBalancer 分发请求。未选此环境时使用静态地址，适合无注册中心的本机调试。四个业务服务可以分别构建和部署，目前共用 MySQL。推荐服务跨模块读取档案、绑定和录取数据，这些读依赖仍需在变更表结构时协调。Redis 保存会话和热点查询，公共查询缓存按数据库和数据版本隔离，失效或缓存故障时可重新查库。推荐参数和数据版本在进程内最多缓存约 30 秒。

- 本机脚本从官方站点下载 Nacos 2.5.2，核验 SHA-256 后解压到忽略目录。默认地址为 [本机控制台](http://127.0.0.1:8848/nacos/)，管理账号为 `nacos`，随机密码保存在 `.workbuddy/cloud/registry.local` 首行。该文件还包含签名材料，不要提交、截图或转发。保留此文件才能重复使用本机注册中心。
- 使用外部 Nacos 时填写 `NACOS_ADDR`、`NACOS_USERNAME`、`NACOS_PASSWORD`。同一环境使用相同的 `NACOS_GROUP` 和 `NACOS_NAMESPACE`。跨主机部署需配置可达的 `SERVICE_BIND_IP`、`NACOS_IP` 和 `GATEWAY_BIND_IP`。对外只开放网关入口。
- 生产环境使用 `SPRING_PROFILES_ACTIVE=prod,nacos`，显式设置两个不同的随机值 `JWT_SECRET`、`INTERNAL_TOKEN`，各至少 32 字节。首次建管理员需配置邮箱和至少 12 位的密码。真实发信需要单独提供 SMTP 配置。模拟验证码仅在独立 `local` 环境可用。
- Bash 启动前先打包并准备外部注册中心。在 `fyp-server` 执行 `mvn -DskipTests package`，然后执行 `SPRING_PROFILES_ACTIVE=nacos SECOND_DATA=1 bash start-services.sh`。如果 `.env` 中已经指定运行环境，确保它与该命令一致。

## 复现验收

将 `DEMO_STUDENT_EMAIL`、`DEMO_STUDENT_PASSWORD`、`DEMO_ADMIN_EMAIL`、`DEMO_ADMIN_PASSWORD` 指向测试账号。`BASE_URL` 默认为 `http://127.0.0.1:8080`。云服务脚本登录后只注销本次会话，以不同端口区分同机实例。

```powershell
python -X utf8 scripts/check_cloud.py --instances 2 --requests 10
python -X utf8 scripts/test_model_strategies.py
python -X utf8 scripts/test_gd2026.py
```

在本机演示缩容时，先运行双实例验收，再执行以下命令。等注册中心更新后重测。第一条命令只会停止本工作区脚本管理的 8182 数据实例。

```powershell
powershell -ExecutionPolicy Bypass -File scripts/stop-dev.ps1 -SecondDataOnly
python -X utf8 scripts/check_cloud.py --instances 1 --requests 10
```

演示结束后可以运行 `powershell -ExecutionPolicy Bypass -File scripts/stop-dev.ps1 -IncludeNacos`，仅停止本工作区运行副本和本地注册中心。加 `-WhatIf` 可预览。前端、MySQL、Redis 以及其他工作区不会受影响。

接口脚本 `test_module4.py` 至 `test_module10.py` 会涉及修改测试档案、提交模拟方案、更新配置和重建统计，请使用独立库和独立 Redis。模块 10 的模拟注册需要用户服务与测试脚本均使用 `SPRING_PROFILES_ACTIVE=local`、`CAPTCHA_MOCK=true` 和 `MAIL_ENABLED=false`。该测试使用静态网关运行。

本次在隔离库和独立端口验证了以下行为。

- 网关连接真实 Nacos，连续 10 次请求各有 5 次到达两个数据实例。停止其中一个后采样的 32 次请求均由剩余实例响应。恢复实例后再次测得 5 比 5。此结果只验证同机分流与摘除，单机注册中心、网关、Redis 和 MySQL 仍有单点故障风险。
- 广东 2025 年物理类的广东技术师范大学网络空间安全专业中，204 组、211 组和 230 民族班独立匹配。211 组缺少两年可比数据，显示待评估。未选化学的考生会被排除在这些要求化学的计划之外。跨年改组只有可唯一匹配时才允许近似，结果标注来源。
- 广东 2026 年专业录取样本目前只覆盖深圳大学 145 条，趋势页标注部分覆盖。目标年缺计划时返回历史参考。评估覆盖率表示已获得评估的志愿占比，不能解释为整套方案录取概率。确认仅保存模拟方案。
- 2025 年广东物理类固定抽取 300 个目标，按同一基准各构造 9 个虚拟位次。三种策略用相同 `sampleId` 和数据版本。下表衡量模拟位次是否达到相应历史录取门槛，未使用真实考生去向。策略间差距很小，不能据此判定某一策略普遍更好。

| 组内门槛策略 | 模拟达线分类准确率 | AUC | Brier 分数 |
|---|---:|---:|---:|
| EASIEST | 0.7948 | 0.8826 | 0.1361 |
| HARDEST | 0.7952 | 0.8828 | 0.1358 |
| MEDIAN | 0.7944 | 0.8820 | 0.1363 |
