package io.github.nokibuzz.faultyshop;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * A small shop service with faults you can switch on. It exists only to demo and evaluate Bootscope.
 * All data is synthetic.
 */
@SpringBootApplication
public class FaultyShopApplication {

    public static void main(String[] args) {
        SpringApplication.run(FaultyShopApplication.class, args);
    }
}
