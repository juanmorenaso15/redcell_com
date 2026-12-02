# ================================
# ETAPA 1: COMPILACIÓN CON MAVEN
# ================================
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /app

COPY pom.xml .
RUN mvn dependency:go-offline

COPY src ./src
RUN mvn clean package -DskipTests

# ================================
# ETAPA 2: EJECUCIÓN (JAVA 21)
# ================================
FROM eclipse-temurin:21-jre
WORKDIR /app

# La aplicación no necesita privilegios de root
RUN useradd --system --uid 10001 --no-create-home app

COPY --from=build /app/target/*.jar app.jar

# Carpeta de los PDF originales (volumen); debe ser del usuario que ejecuta la aplicación
RUN mkdir -p /data/pdfs && chown -R app:app /data
VOLUME /data/pdfs

USER app

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java -XX:+ExitOnOutOfMemoryError -Dserver.port=${PORT:-8080} -jar app.jar"]