# ==============================================================================
# ateng-solid-server 极简多阶段构建 Dockerfile（同源双装配：覆盖单体与 Cloud 三壳）
# 构建参数 MODULE_PATH 可选：
#   - ateng-solid-bootstrap（默认，业务口 28100 / 管理口 29100）
#   - ateng-solid-cloud/ateng-solid-cloud-gateway（业务口 28100 / 管理口 29100）
#   - ateng-solid-cloud/ateng-solid-cloud-auth（业务口 28101 / 管理口 29101）
#   - ateng-solid-cloud/ateng-solid-cloud-system（业务口 28102 / 管理口 29102）
# ==============================================================================
ARG BASE_IMAGE_REGISTRY=docker.io
ARG BASE_JRE_IMAGE=ghcr.io/atengk/openjdk21-jre:21-bookworm
ARG MODULE_PATH=ateng-solid-bootstrap
ARG APP_PORT=28100
ARG MANAGEMENT_PORT=29100

FROM --platform=$BUILDPLATFORM ${BASE_IMAGE_REGISTRY}/library/maven:3.9.9-eclipse-temurin-21-noble AS builder

ARG MAVEN_MIRROR_URL=""
ARG APP_VERSION=""
ARG MODULE_PATH

WORKDIR /build

COPY . ./

RUN set -eu; \
    MVN_ARGS=""; \
    if [ -n "${MAVEN_MIRROR_URL}" ]; then \
        printf '<settings><mirrors><mirror><id>custom-mirror</id><mirrorOf>*</mirrorOf><url>%s</url></mirror></mirrors></settings>\n' "${MAVEN_MIRROR_URL}" > /tmp/maven-settings.xml; \
        MVN_ARGS="-s /tmp/maven-settings.xml"; \
    fi; \
    if [ -n "${APP_VERSION}" ]; then \
        mvn -B -ntp ${MVN_ARGS} versions:set "-DnewVersion=${APP_VERSION}" -DprocessAllModules=true -DgenerateBackupPoms=false; \
    fi; \
    mvn -B -ntp ${MVN_ARGS} -pl "${MODULE_PATH}" -am package -DskipTests; \
    JAR_FILE=""; \
    for jar in "${MODULE_PATH}"/target/*.jar; do \
        [ -f "${jar}" ] || continue; \
        case "${jar}" in \
            *.jar.original|*-sources.jar|*-javadoc.jar) continue ;; \
        esac; \
        JAR_FILE="${jar}"; \
        break; \
    done; \
    test -n "${JAR_FILE}" && test -s "${JAR_FILE}"; \
    cp "${JAR_FILE}" /build/app.jar

# 运行阶段：复用 deploy-templates 自建 OpenJDK 21 JRE 基础运行镜像（非 root 10001、tini、curl 与中文字体）
# hadolint ignore=DL3006
FROM ${BASE_JRE_IMAGE}

ARG APP_PORT=28100
ARG MANAGEMENT_PORT=29100

LABEL org.opencontainers.image.title="ateng-solid-server" \
      org.opencontainers.image.description="ateng-solid 企业级多租户管理后台后端服务" \
      org.opencontainers.image.licenses="Apache-2.0"

ENV SPRING_PROFILES_ACTIVE=prod \
    APP_PORT=${APP_PORT} \
    MANAGEMENT_PORT=${MANAGEMENT_PORT}

WORKDIR /opt/app

COPY --from=builder --chown=root:root --chmod=0444 /build/app.jar /opt/app/app.jar

USER 10001:10001

EXPOSE ${APP_PORT}

# 启用全量扩展并执行首次 Flyway 建表冷启耗时可达 150s+，延长 start-period 并缩短探测间隔以兼顾冷启容忍与热启收敛
HEALTHCHECK --interval=15s --timeout=5s --start-period=120s --retries=6 \
    CMD curl -fsS "http://127.0.0.1:${MANAGEMENT_PORT}/actuator/health/readiness" || exit 1

ENTRYPOINT ["/usr/bin/tini", "--", "java", "-jar", "/opt/app/app.jar"]
