package com.terminal.config;

import com.terminal.service.ConnectionPoolManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;

@Configuration
public class ShutdownConfig {

    @Autowired
    private ConnectionPoolManager connectionPoolManager;

    @EventListener(ContextClosedEvent.class)
    public void onShutdown() {
        // 应用关闭时释放所有连接池
        System.out.println("收到应用关闭事件，正在释放连接池...");
        connectionPoolManager.closeAllPools();
    }
}
