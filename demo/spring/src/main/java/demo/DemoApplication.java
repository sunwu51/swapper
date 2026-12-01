package demo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@SpringBootApplication
@RestController
public class DemoApplication {
    public static void main(String[] args) {
        SpringApplication app = new SpringApplication(DemoApplication.class);
        app.setDefaultProperties(java.util.Map.of("server.port", "8080", "server.tomcat.threads.max", "4", "spring.main.lazy-initialization", "true"));
        app.run(args);
    }

    @GetMapping("/hello")
    public String hello(@RequestParam(defaultValue = "Swapper") String name) {
        return greet(name);
    }

    public String greet(String name) {
        return "Hello, " + name + "! Running inside your browser.";
    }
}
