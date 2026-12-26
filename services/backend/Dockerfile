FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
RUN mvn -B -q -DskipTests dependency:go-offline
COPY src ./src
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 10001 --create-home retell
COPY --from=build /workspace/target/retell-backend-0.1.0.jar /app/app.jar
USER 10001
EXPOSE 5080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
