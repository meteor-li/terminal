package com.terminal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class TerminalApplication {

    public static void main(String[] args) {
        SpringApplication.run(TerminalApplication.class, args);
        System.out.println("========================================");
        System.out.println("Web Terminal Started!");
        System.out.println("Web Terminal: http://localhost:8080/terminal");
        System.out.println("Linux Terminal: http://localhost:8080/terminal/terminal");
        System.out.println("sqlDefault Console:   http://localhost:8080/terminal/sqlDefault");
        System.out.println("SQL Console:   http://localhost:8080/terminal/sql");
        System.out.println("Web File Manager:   http://localhost:8080/terminal/file");
        System.out.println("Web File All Manager:   http://localhost:8080/terminal/fileAll");
        System.out.println("PortProxy:   http://localhost:8080/terminal/proxy");
        System.out.println("========================================");
    }

}
