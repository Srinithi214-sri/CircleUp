FROM maven:3.9.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .
RUN mvn -B -ntp dependency:go-offline

COPY src ./src
RUN mvn -B -ntp package -DskipTests

FROM eclipse-temurin:21-jre

WORKDIR /app

RUN useradd --system --create-home --uid 10001 appuser
COPY --from=build /app/target/event-service-0.0.1-SNAPSHOT.jar /app/app.jar

USER appuser
EXPOSE 8083

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
