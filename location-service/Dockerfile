# Stage 1: build the jar (you don't need to run Maven yourself first).
# Not Alpine: the build downloads a glibc protoc binary for src/main/proto.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
# The cache keeps downloaded dependencies between builds. Tests run with ./mvnw test
# (the Valkey repository tests need a reachable Valkey, so they are not run here).
RUN --mount=type=cache,target=/root/.m2,id=circleup-m2,sharing=locked \
    sh mvnw -B -ntp package -DskipTests

# Stage 2: the image that runs contains only Java and the jar
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8087
ENTRYPOINT ["java", "-jar", "app.jar"]
