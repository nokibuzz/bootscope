package io.github.nokibuzz.bootscope.cli;

import io.github.nokibuzz.bootscope.core.BootscopeService;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorClient;
import io.github.nokibuzz.bootscope.core.config.ConfigLoader;
import io.github.nokibuzz.bootscope.core.config.Settings;
import java.nio.file.Path;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class BootscopeConfiguration {

    @Bean
    Settings bootscopeSettings(BootscopeProperties props) {
        Path config = props.config() == null || props.config().isBlank() ? null : Path.of(props.config());
        return new ConfigLoader().load(config, props.targets(), Path.of(System.getProperty("user.home")));
    }

    @Bean
    BootscopeService bootscopeService(Settings settings) {
        return new BootscopeService(settings, new ActuatorClient(), Clock.systemUTC());
    }
}
