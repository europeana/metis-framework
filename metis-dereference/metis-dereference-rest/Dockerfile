FROM eclipse-temurin:24-jre@sha256:8cb2387a28af84cf0db0948d9c67d4480192f4e567027a3963f145d218e8b4f2

ARG METIS_RUNTIME_ID=4004
RUN groupadd --gid "$METIS_RUNTIME_ID" metis \
    && useradd --uid "$METIS_RUNTIME_ID" --gid "$METIS_RUNTIME_ID" --create-home metis
COPY --chmod=0444 target/*.jar /app.jar

USER ${METIS_RUNTIME_ID}:${METIS_RUNTIME_ID}
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app.jar"]
