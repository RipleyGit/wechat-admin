# 微信运营台后端 API 镜像。
#
# 构建上下文里必须同时有本文件和 wx-api.jar（deploy.yml 会把两者放到同一个
# 发布目录）。本地验证：
#   docker build -t wechat-admin:latest .
#
# 运行用 deploy/docker-compose.yml（host 网络 + env_file，见该文件注释）。
FROM eclipse-temurin:8-jre-jammy

# TZ 必须设：日志按当地时间滚动，jvm 也按 TZ 解析时间。
# JAVA_OPTS 是默认值，env_file 里的同名变量会覆盖它。
ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    JAVA_OPTS="-Xms128m -Xmx384m -XX:MaxMetaspaceSize=128m -Xss512k -XX:+ExitOnOutOfMemoryError"

# logback 的 ./logs 相对路径以 WORKDIR 为基准（logback-spring.xml 里是 ./logs/wx.%d.log）
WORKDIR /app
COPY wx-api.jar /app/app.jar

# 应用默认监听 127.0.0.1:18088（application-prod.yml 的 SERVER_ADDRESS/SERVER_PORT）
EXPOSE 18088

# 启动时间含 Nacos 拉取，实测 34–39 秒，网络差时更久，start-period 给足
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
  CMD curl -s -o /dev/null --max-time 3 http://127.0.0.1:18088/wx/ || exit 1

# 不用 exec-form：需要 $JAVA_OPTS 展开。sh -c 里 exec 让 java 成为 1 号进程，能收到 SIGTERM
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
