# Container image for MCP clients that start servers with Docker, and for the MCP Registry (registryType "oci").
# Build context: a folder that contains the released bootscope.jar. The registry workflow builds it.
FROM eclipse-temurin:21-jre

ARG VERSION=dev
LABEL io.modelcontextprotocol.server.name="io.github.nokibuzz/bootscope" \
      org.opencontainers.image.source="https://github.com/nokibuzz/bootscope" \
      org.opencontainers.image.description="Read-only MCP server that lets an AI agent diagnose a running Spring Boot app through Actuator." \
      org.opencontainers.image.licenses="Apache-2.0" \
      org.opencontainers.image.version="${VERSION}"

RUN useradd --system --create-home --home-dir /home/bootscope bootscope
COPY bootscope.jar /opt/bootscope/bootscope.jar
USER bootscope
WORKDIR /home/bootscope

# stdio MCP server. Run with: docker run -i --rm ghcr.io/nokibuzz/bootscope --target http://host.docker.internal:8080/actuator
ENTRYPOINT ["java", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", "-jar", "/opt/bootscope/bootscope.jar"]
