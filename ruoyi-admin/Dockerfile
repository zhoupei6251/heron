# 生产头条镜像：同一 heron:prod 内装 JDK 21、Node 和锁定的 Playwright/Chromium。
# worker 文件由 ruoyi-admin/pom.xml 的 toutiao-worker 执行从 data/tools/toutiao 复制到 target/toutiao。
FROM bellsoft/liberica-openjdk-rocky:21.0.13-cds AS jdk
RUN mkdir -p /opt/java && cp -a "${JAVA_HOME}/." /opt/java/

FROM mcr.microsoft.com/playwright:v1.65.2-noble
USER root
COPY --from=jdk /opt/java/ /opt/java/
ENV JAVA_HOME=/opt/java PATH=/opt/java/bin:$PATH
WORKDIR /heron/server/data/tools/toutiao
COPY target/toutiao/package.json target/toutiao/package-lock.json ./
RUN npm ci --omit=dev && npm cache clean --force
COPY target/toutiao/publish.mjs ./
COPY target/toutiao/login.mjs ./
WORKDIR /heron/server

LABEL maintainer="Lion Li"

RUN mkdir -p /heron/server/logs \
    /heron/server/temp \
    /heron/skywalking/agent

ENV SERVER_PORT=8080 SNAIL_JOB_PORT=28080 SNAIL_AI_PORT=38080 LANG=C.UTF-8 LC_ALL=C.UTF-8 JAVA_OPTS=""

EXPOSE ${SERVER_PORT}
# 暴露 snail 客户端端口 用于定时任务调度中心通信
EXPOSE ${SNAIL_JOB_PORT}
EXPOSE ${SNAIL_AI_PORT}

ADD ./target/heron.jar ./app.jar
COPY src/main/resources/toutiao/toutiao-account.example.json ./toutiao-account.example.json

SHELL ["/bin/bash", "-c"]

ENTRYPOINT java -Djava.security.egd=file:/dev/./urandom -Dserver.port=${SERVER_PORT} \
           -Dsnail-job.port=${SNAIL_JOB_PORT} \
           -Dsnail-ai.port=${SNAIL_AI_PORT} \
           # 应用名称 如果想区分集群节点监控 改成不同的名称即可
           #-Dskywalking.agent.service_name=heron-server \
           #-javaagent:/heron/skywalking/agent/skywalking-agent.jar \
           -XX:+HeapDumpOnOutOfMemoryError -XX:+UseZGC ${JAVA_OPTS} \
           -jar app.jar
