package com.terminal.controller;

import com.terminal.service.LogViewerService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 日志控制器
 */
@RestController
@RequestMapping("/api/logs")
@CrossOrigin(origins = "*")
public class LogController {

    @Autowired
    private LogViewerService logViewerService;

    @GetMapping("/files")
    public Map<String, Object> listFiles(
            @RequestParam(defaultValue = "") String path,
            @RequestParam(defaultValue = "/var/log") String basePath) {
        Map<String, Object> result = new HashMap<>();
        try {
            List<Map<String, Object>> files = logViewerService.getLogFiles(path, basePath);
            result.put("success", true);
            result.put("data", files);
            result.put("currentPath", path);
            result.put("basePath", basePath);
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }

    @GetMapping("/read")
    public Map<String, Object> readLog(
            @RequestParam String path,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "100") int pageSize,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String level,
            @RequestParam(defaultValue = "UTF-8") String encoding) {
        try {
            // 使用流式读取，支持大文件
            return logViewerService.readLog(path, page, pageSize, keyword, level, encoding);
        } catch (Exception e) {
            Map<String, Object> result = new HashMap<>();
            result.put("success", false);
            result.put("error", e.getMessage());
            return result;
        }
    }

    @GetMapping("/search")
    public Map<String, Object> searchLog(
            @RequestParam String path,
            @RequestParam String keyword,
            @RequestParam(defaultValue = "3") int context,
            @RequestParam(defaultValue = "UTF-8") String encoding) {
        try {
            return logViewerService.searchLog(path, keyword, context, encoding);
        } catch (Exception e) {
            Map<String, Object> result = new HashMap<>();
            result.put("success", false);
            result.put("error", e.getMessage());
            return result;
        }
    }

    @GetMapping("/check")
    public Map<String, Object> checkPath(@RequestParam String path) {
        Map<String, Object> result = new HashMap<>();
        result.put("exists", logViewerService.checkPath(path));
        return result;
    }

    @GetMapping("/download")
    public ResponseEntity<Resource> downloadLog(@RequestParam String path) {
        try {
            java.nio.file.Path filePath = logViewerService.downloadLog(path);
            Resource resource = new FileSystemResource(filePath.toFile());

            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + filePath.getFileName().toString() + "\"")
                    .body(resource);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }
    }
}
