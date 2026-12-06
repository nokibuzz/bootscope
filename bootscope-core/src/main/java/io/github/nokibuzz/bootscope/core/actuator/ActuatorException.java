package io.github.nokibuzz.bootscope.core.actuator;

/** The target could not be reached, or answered with an unexpected status. */
public class ActuatorException extends RuntimeException {

    public ActuatorException(String message) {
        super(message);
    }

    public ActuatorException(String message, Throwable cause) {
        super(message, cause);
    }
}
