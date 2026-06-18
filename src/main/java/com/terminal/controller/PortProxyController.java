package com.terminal.controller;

import com.terminal.service.PortProxyService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 端口代理控制器
 */
@RestController
@RequestMapping("/api/proxy")
@CrossOrigin(origins = "*")
public class PortProxyController {

    @Autowired
    private PortProxyService portProxyService;

    @PostMapping("/create")
    public Map<String, Object> createProxy(@RequestBody Map<String, Object> request) {
        Map<String, Object> result = new HashMap<>();
        try {
            String name = (String) request.get("name");
            String remoteHost = (String) request.get("remoteHost");
            int remotePort = (Integer) request.get("remotePort");
            int localPort = (Integer) request.get("localPort");
            String sshHost = (String) request.get("sshHost");
            int sshPort = (Integer) request.getOrDefault("sshPort", 22);
            String sshUsername = (String) request.get("sshUsername");
            String sshPassword = (String) request.get("sshPassword");
            boolean useLocalServer = (Boolean) request.getOrDefault("useLocalServer", false);

            PortProxyService.ProxyInfo proxyInfo = portProxyService.createProxy(
                    name, remoteHost, remotePort, localPort,
                    sshHost, sshPort, sshUsername, sshPassword, useLocalServer);

            result.put("success", true);
            result.put("message", "代理创建成功");
            result.put("proxyId", proxyInfo.getId());
            result.put("localPort", localPort);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    @PostMapping("/stop")
    public Map<String, Object> stopProxy(@RequestParam String proxyId) {
        Map<String, Object> result = new HashMap<>();
        try {
            portProxyService.stopProxy(proxyId);
            result.put("success", true);
            result.put("message", "代理已停止");
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/list")
    public Map<String, Object> listProxies() {
        Map<String, Object> result = new HashMap<>();
        List<PortProxyService.ProxyInfo> proxies = portProxyService.listProxies();
        result.put("success", true);
        result.put("data", proxies);
        return result;
    }

    @GetMapping("/status")
    public Map<String, Object> getProxyStatus(@RequestParam String proxyId) {
        Map<String, Object> result = new HashMap<>();
        PortProxyService.ProxyInfo proxy = portProxyService.getProxyStatus(proxyId);
        if (proxy != null) {
            result.put("success", true);
            result.put("data", proxy);
        } else {
            result.put("success", false);
            result.put("message", "代理不存在");
        }
        return result;
    }
}