# Builds the Spring Boot backend. Works with either build context:
#   - repository root (Render: dockerfilePath ./backend/Dockerfile)
#   - the backend/ folder (Railway with Root Directory = backend)
FROM eclipse-temurin:17-jdk-jammy AS build
WORKDIR /ctx
COPY . .
RUN set -e; if [ -d backend ]; then cd backend; fi; chmod +x ./mvnw && ./mvnw -B -DskipTests clean package && mkdir -p /out && cp target/*.jar /out/app.jar

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
RUN useradd --system --no-create-home lendex
COPY --from=build /out/app.jar app.jar
USER lendex
# The platform sets PORT; the app listens on it (default 8080).
EXPOSE 8080
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","app.jar"]
