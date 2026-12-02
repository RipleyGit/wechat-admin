# 微信运营台后端 API 镜像。
#
# 在 GitHub Actions 里构建（deploy.yml 的 build job）：先用 JDK 8 打出
# target/wx-api.jar，再以 api/ 为构建上下文 docker build，推到 registry.bleem.site。
# 本地验证：
#   cd api && mvn -DskipTests package && docker build -t wechat-admin:test .
#
# 分层：Spring Boot layertools 把 fat jar 拆成 dependencies / loader / application
# 几层。依赖层约 95MB、很少变化，配合 deploy.yml 里的 rewrite-timestamp，每次构建
# 得到相同的层 digest，push 时 registry 已有就跳过；日常部署只传几百 KB 的
# application 层。registry 在 NAS 上，经跳板机转发的上行只有约 340KB/s，
# 不分层的话每次都要传完整的 98MB jar。
FROM eclipse-temurin:8-jre-jammy AS layers
WORKDIR /build
COPY target/wx-api.jar app.jar
RUN java -Djarmode=layertools -jar app.jar extract

FROM eclipse-temurin:8-jre-jammy

# TZ 必须设：日志按当地时间滚动，jvm 也按 TZ 解析时间。
# JAVA_OPTS 是默认值，docker run -e JAVA_OPTS=... 可以覆盖。
# 运行参数（PROFILE_ACTIVE / NACOS_REMOTE_FIRST / SERVER_ADDRESS）在 deploy.yml 的
# docker run 里显式给出，这里不内置。
ENV TZ=Asia/Shanghai \
    LANG=C.UTF-8 \
    JAVA_OPTS="-Xms128m -Xmx384m -XX:MaxMetaspaceSize=128m -Xss512k -XX:+ExitOnOutOfMemoryError"

# logback 的 ./logs 相对路径以 WORKDIR 为基准（logback-spring.xml 里是 ./logs/wx.%d.log）
WORKDIR /app

# 变化频率从低到高排列，前面的层能最大程度复用
COPY --from=layers /build/dependencies/ ./
COPY --from=layers /build/spring-boot-loader/ ./
COPY --from=layers /build/snapshot-dependencies/ ./
COPY --from=layers /build/application/ ./

# 应用默认监听 127.0.0.1:18088（application-prod.yml 的 SERVER_ADDRESS/SERVER_PORT）
EXPOSE 18088

# 启动时间含 Nacos 拉取，实测 34–39 秒，网络差时更久，start-period 给足
HEALTHCHECK --interval=30s --timeout=5s --start-period=120s --retries=3 \
  CMD curl -s -o /dev/null --max-time 3 http://127.0.0.1:18088/wx/ || exit 1

# 不用 exec-form：需要 $JAVA_OPTS 展开。sh -c 里 exec 让 java 成为 1 号进程，能收到 SIGTERM。
# Spring Boot 2.7 的启动类在 org.springframework.boot.loader（3.2 起才改到 .launch 包）。
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS org.springframework.boot.loader.JarLauncher"]
