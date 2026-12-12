#!/usr/bin/env bash
# 启动全部后端服务（网关 + 四个业务服务）。
#
# 注意：本机环境存在 SERVER__PORT 环境变量，会覆盖 application.yml 中的 server.port
#       （Spring Boot 宽松绑定，双下划线等价于 server.port），因此这里显式指定端口。
#
# 数据库密码等敏感信息放在同目录 .env 中（已加入 .gitignore），不要写进代码。
set -e
cd "$(dirname "$0")"

if [ -f .env ]; then
  set -a
  . ./.env
  set +a
fi

if [[ "$SECOND_DATA" == 1 && ",$SPRING_PROFILES_ACTIVE," != *,nacos,* ]]; then
  echo "第二个实例需启用 nacos profile" >&2
  exit 1
fi

# 优先使用 JAVA_HOME（JDK 17）；PATH 中的 java 可能是 JDK 25
JAVA_BIN="java"
if [ -n "$JAVA_HOME" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  JAVA_BIN="$JAVA_HOME/bin/java"
fi

"$JAVA_BIN" -jar user-service/target/user-service-1.0.0.jar --server.port=8081 &
"$JAVA_BIN" -jar data-service/target/data-service-1.0.0.jar --server.port=8082 &
"$JAVA_BIN" -jar recommend-service/target/recommend-service-1.0.0.jar --server.port=8083 &
"$JAVA_BIN" -jar analysis-service/target/analysis-service-1.0.0.jar --server.port=8084 &
if [[ "$SECOND_DATA" == 1 ]]; then
  "$JAVA_BIN" -jar data-service/target/data-service-1.0.0.jar --server.port=8182 &
fi
"$JAVA_BIN" -jar gaokao-gateway/target/gaokao-gateway-1.0.0.jar --server.port=8080 &

echo "服务已启动：gateway=8080 user=8081 data=8082 recommend=8083 analysis=8084"
echo "自检：curl --noproxy '*' http://127.0.0.1:8080/api/user/ping"
wait
