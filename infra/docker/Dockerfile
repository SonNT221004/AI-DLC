# syntax=docker/dockerfile:1.7
# Một Dockerfile cho cả 3 app; chọn app bằng build arg MODULE (gateway | backend | worker).
# Build context là thư mục gốc repo.

FROM eclipse-temurin:21-jdk AS build
ARG MODULE
WORKDIR /src
COPY . .
# gradlew có thể mang CRLF khi checkout trên Windows.
RUN sed -i 's/\r$//' gradlew && chmod +x gradlew
# sharing=locked: compose build song song 3 app không ghi đè cache Gradle của nhau.
RUN --mount=type=cache,target=/root/.gradle,sharing=locked \
    ./gradlew :${MODULE}:bootJar --no-daemon --console=plain -x test

FROM eclipse-temurin:21-jre
ARG MODULE
WORKDIR /app
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*
COPY --from=build /src/${MODULE}/build/libs/app.jar /app/app.jar
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
