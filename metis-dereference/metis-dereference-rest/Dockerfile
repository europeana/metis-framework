FROM eclipse-temurin:21-jre@sha256:29a28010cbba870b62ada5c495c258393aef8476c9ba886059de4901024bbd6b

ARG METIS_RUNTIME_ID=4004
RUN groupadd --gid "$METIS_RUNTIME_ID" metis \
    && useradd --uid "$METIS_RUNTIME_ID" --gid "$METIS_RUNTIME_ID" --create-home metis
COPY --chmod=0444 target/*.jar /app.jar

USER ${METIS_RUNTIME_ID}:${METIS_RUNTIME_ID}
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app.jar"]
