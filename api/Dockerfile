# Stage 1: build the jar with the Maven wrapper (no Maven needed on the host)
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
# Tests run in CI; the image build only packages the jar
RUN ./mvnw -B -q package -DskipTests

# Stage 2: small runtime image with only the JRE and the jar
FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd --system --uid 1001 voltwatch
COPY --from=build /app/target/voltwatch-api-*.jar app.jar
USER voltwatch
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
