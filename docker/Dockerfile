# syntax=docker/dockerfile:1
# アプリ本体と決済スタブで共用する。MODULE に app か payment-stub を渡す。
FROM eclipse-temurin:25-jdk AS build
ARG MODULE
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn .mvn
COPY config config
COPY app/pom.xml app/pom.xml
COPY payment-stub/pom.xml payment-stub/pom.xml
COPY app/src app/src
COPY payment-stub/src payment-stub/src
RUN --mount=type=cache,target=/root/.m2 \
    chmod +x mvnw && ./mvnw -B -q -pl "${MODULE}" -am -DskipTests -Dcheckstyle.skip -Djacoco.skip package \
    && cp "${MODULE}/target/${MODULE}.jar" /app.jar

FROM eclipse-temurin:25-jre
# 修正版が出ている OS パッケージの脆弱性を取り込む。pebble は Ubuntu の基本イメージに入っているが使わないため消す（Trivy の指摘）。
RUN apt-get update && apt-get upgrade -y --no-install-recommends && rm -rf /var/lib/apt/lists/* /usr/bin/pebble \
    && groupadd --system app && useradd --system --gid app --no-create-home app
COPY --from=build /app.jar /opt/app/app.jar
COPY docker/healthcheck.sh /opt/app/healthcheck.sh
RUN chmod 0555 /opt/app/healthcheck.sh
USER app
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/opt/app/app.jar"]
