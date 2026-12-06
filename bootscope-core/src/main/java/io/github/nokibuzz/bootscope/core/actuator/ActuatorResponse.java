package io.github.nokibuzz.bootscope.core.actuator;

import tools.jackson.databind.JsonNode;

/**
 * A parsed Actuator response.
 *
 * @param status HTTP status code
 * @param body   parsed JSON body, or a missing node when the body was empty or not JSON
 * @param bytes  size of the raw body, used for reporting how much data was summarized
 * @param raw    the raw body, kept so that full data can be saved as a reference
 */
public record ActuatorResponse(int status, JsonNode body, int bytes, String raw) {

    public boolean found() {
        return status != 404;
    }
}
