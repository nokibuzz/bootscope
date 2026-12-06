package io.github.nokibuzz.bootscope.cli;

import io.github.nokibuzz.bootscope.core.BootscopeService;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorClient;
import io.github.nokibuzz.bootscope.core.output.DumpStore;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.target.TargetRegistry;
import java.nio.file.Path;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class BootscopeConfiguration {

    @Bean
    BootscopeService bootscopeService(BootscopeProperties props) {
        return new BootscopeService(
                TargetRegistry.parse(props.targets()),
                new ActuatorClient(),
                new DumpStore(Path.of(props.dumpDir())),
                Masker.defaults(),
                props.maxResponseTokens());
    }
}
