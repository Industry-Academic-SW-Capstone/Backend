package grit.launch.socket;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

// grit.stockIt 밖에 두는 이유는 다른 서비스 실행 클래스와 같다(MarketApplication). 이 모듈은 grit.stockIt.socket 만 가진다.
@SpringBootApplication(scanBasePackages = "grit.stockIt.socket")
@ConfigurationPropertiesScan("grit.stockIt.socket")
public class SocketApplication {

    public static void main(String[] args) {
        SpringApplication.run(SocketApplication.class, args);
    }
}
