package jp.kakuu.paymentstub;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** 決済代行の試験用スタブ。依頼書 別紙4 の API と、試験から選べる 5 つの起こし方を持つ。 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class PaymentStubApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentStubApplication.class, args);
    }
}
