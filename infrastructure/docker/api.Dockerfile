FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY backend/ ./
RUN mvn -B -pl api -am -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/api/target/api-0.1.0-SNAPSHOT.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
