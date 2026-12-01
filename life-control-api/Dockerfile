# ============================================
# LifeControl API - Dockerfile Multi-Entorno
# ============================================
# Build the JAR locally FIRST:
#   cd life-control-api && ./gradlew bootJar -Pprofile=dev
# Then build the Docker image:
#   docker build -t life-control-api:latest .
# ============================================

# ETAPA ÚNICA: Ejecución (RUN)
# El JAR se buildea LOCALMENTE para evitar depender de internet
# dentro del contenedor Docker (problemas comunes de DNS/proxy)
#
# La imagen base no se escribe acá. `JAVA_BASE_IMAGE` es una key de `docker/.env.template`, el compose
# la pasa como build arg y `docker/scripts/tests/image-pins.test.sh` falla si esta línea, la key y el
# default del compose divergen. Un Dockerfile que nombra su propia imagen base es un pin que ningún
# chequeo mira: así `eclipse-temurin:21-jre-alpine` podía cambiar de generación sin un commit acá.
# El default del ARG mantiene `docker build .` funcionando fuera de compose, con el mismo valor.
ARG JAVA_BASE_IMAGE=eclipse-temurin:21-jre-alpine
FROM ${JAVA_BASE_IMAGE}

ARG APP_USER=appuser
ARG APP_GROUP=appgroup
ARG APP_VERSION=0.0.1-SNAPSHOT
ARG JAR_FILE=build/libs/life-control-api-${APP_VERSION}.jar
# Revisión git inyectada en build-time para trazabilidad de la imagen
ARG GIT_COMMIT=unknown

ENV SERVER_PORT=${SERVER_PORT:-8082}
# No SPRING_PROFILES_ACTIVE default: an image must not bake a `dev` profile. The application
# refuses to start when its effective profile would be `dev` without the variable being declared,
# so a container started without it (plain `docker run`, or a compose service that stopped
# requiring it) fails loudly instead of logging every HTTP request and response body.
# The heap is a FRACTION of the container limit, never the limit itself. This image shipped
# `-Xms256m -Xmx512m` while `docker/docker-compose.yml` caps the service at 512m, so the heap alone could
# claim the whole cgroup and there was nothing left for what the JVM needs beside it: metaspace, the JIT
# code cache, thread stacks, direct buffers. Measured 2026-11-30: the container was killed by its own
# cgroup (`constraint=CONSTRAINT_MEMCG`, `anon-rss:518056kB`) every 20 s while it was still building the
# Spring context, and it never opened its port. A percentage cannot drift from the limit the way two
# literals can: raise LIFECONTROL_API_MEMORY_LIMIT and the heap follows with the headroom intact.
# `-Xms` stays low on purpose: the old 256m was half of a 512m container committed before the first class
# loaded, and a committed heap is memory the cgroup has already spent.
ENV JAVA_OPTS="-Xms128m -XX:MaxRAMPercentage=60 -XX:+UseG1GC -XX:+UseContainerSupport"

EXPOSE ${SERVER_PORT}

# Copiar JAR pre-buildeado localmente
COPY ${JAR_FILE} /app/app.jar

# Verificar que el JAR existe y no está vacío
RUN ls -la /app/app.jar && \
    if [ ! -s /app/app.jar ]; then \
        echo "JAR FILE IS EMPTY!"; \
        exit 1; \
    fi

# Crear usuario/grupo sin depender de apk
RUN addgroup -g 1001 ${APP_GROUP} && \
    adduser -u 1001 -G ${APP_GROUP} -s /bin/sh -D ${APP_USER}

USER ${APP_USER}

WORKDIR /app

LABEL maintainer="LifeControl Team" \
      version="${APP_VERSION}" \
      description="LifeControl API with multi-environment support" \
      org.opencontainers.image.revision="${GIT_COMMIT}"

HEALTHCHECK --interval=30s \
            --timeout=3s \
            --start-period=60s \
            --retries=3 \
  CMD wget -qO- http://localhost:${SERVER_PORT:-8082}/actuator/health || exit 1

# exec para que java sea PID 1 y reciba SIGTERM (graceful shutdown)
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
