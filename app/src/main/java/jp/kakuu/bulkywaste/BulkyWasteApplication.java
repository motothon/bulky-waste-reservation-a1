package jp.kakuu.bulkywaste;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BulkyWasteApplication {

    public static void main(String[] args) {
        SpringApplication.run(BulkyWasteApplication.class, args);
    }
}
