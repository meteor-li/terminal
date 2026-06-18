package com.terminal.controller;

import com.terminal.service.MonitorService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

/**
 * 监控控制器
 */
@RestController
@RequestMapping("/api/monitor")
@CrossOrigin(origins = "*")
public class MonitorController {

    @Autowired
    private MonitorService monitorService;

    @GetMapping("/overview")
    public Map<String, Object> getOverview() {
        return monitorService.getSystemOverview();
    }

    @GetMapping("/cpu")
    public Map<String, Object> getCpu() {
        return monitorService.getCpuInfo();
    }

    @GetMapping("/memory")
    public Map<String, Object> getMemory() {
        return monitorService.getMemoryInfo();
    }

    @GetMapping("/disk")
    public Map<String, Object> getDisk() {
        Map<String, Object> result = new HashMap<>();
        result.put("disks", monitorService.getDiskInfo());
        result.put("filesystems", monitorService.getFileSystemInfo());
        return result;
    }

    @GetMapping("/network")
    public Map<String, Object> getNetwork() {
        Map<String, Object> result = new HashMap<>();
        result.put("networks", monitorService.getNetworkInfo());
        return result;
    }

    @GetMapping("/processes")
    public Map<String, Object> getProcesses() {
        Map<String, Object> result = new HashMap<>();
        result.put("processes", monitorService.getProcessInfo());
        return result;
    }

    @GetMapping("/all")
    public Map<String, Object> getAllMetrics() {
        return monitorService.getAllMetrics();
    }
}