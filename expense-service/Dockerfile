# Stage 1: build the jar (you don't need to run Maven yourself first)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
# The cache keeps downloaded dependencies between builds. Tests run in CI or with ./mvnw test.
RUN --mount=type=cache,target=/root/.m2,id=circleup-m2,sharing=locked \
    sh mvnw -B -ntp package -DskipTests

# Stage 2: the image that runs contains only Java and the jar
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8083
ENTRYPOINT ["java", "-jar", "app.jar"]
