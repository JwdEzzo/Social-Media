# ---- build stage: JDK + Maven, thrown away after the jar is built ----
FROM eclipse-temurin:24-jdk AS build
WORKDIR /app

# Build files first: this layer (the Maven download plus dependencies) is reused
# until pom.xml or the wrapper changes, not rebuilt on every source edit.
# The wrapper is distributionType=only-script, so there is no wrapper jar to copy.
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline

# Tests run in CI; Testcontainers would need Docker inside this build anyway
COPY src src
RUN ./mvnw -B -q package -DskipTests

# ---- run stage: only a JRE and the jar ----
FROM eclipse-temurin:24-jre
WORKDIR /app
RUN useradd --system --uid 1001 spring
# project-0.0.1-SNAPSHOT.jar; the plain jar is kept as .jar.original, which doesn't match
COPY --from=build /app/target/project-*.jar app.jar
USER spring
EXPOSE 8080
# Size the heap from the container's memory limit instead of the JVM's 25% default
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
