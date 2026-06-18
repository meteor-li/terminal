package com.terminal.config;

import com.terminal.handler.SSHWebSocketHandler;
import com.terminal.handler.TerminalWebSocketHandler;
import com.terminal.interceptor.WebSocketLoginInterceptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {

    @Autowired
    private TerminalWebSocketHandler terminalWebSocketHandler;

    @Autowired
    private SSHWebSocketHandler sshWebSocketHandler;

    @Autowired
    private WebSocketLoginInterceptor webSocketLoginInterceptor;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Linux 终端
        registry.addHandler(terminalWebSocketHandler, "/ws/terminal")
                .addInterceptors(webSocketLoginInterceptor)
                .setAllowedOrigins("*");

        // SSH 终端
        registry.addHandler(sshWebSocketHandler, "/ws/ssh")
                .addInterceptors(webSocketLoginInterceptor)
                .setAllowedOrigins("*");

    }
}
