package com.terminal.controller;

import com.terminal.dto.ExportRequest;
import com.terminal.dto.SQLRequest;
import com.terminal.service.SQLExecutorPoolService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 数据库控制器
 */
@RestController
@RequestMapping("/api/sql")
@CrossOrigin(origins = "*")
public class SQLController {

    @Autowired
    private SQLExecutorPoolService sqlExecutorPoolService;

    @PostMapping("/execute")
    public Map<String, Object> executeSQL(@RequestBody SQLRequest request) {
        return sqlExecutorPoolService.executeSQL(request);
    }

    @PostMapping("/export")
    public ResponseEntity<byte[]> exportTable(@RequestBody ExportRequest request, HttpServletResponse response) {
        try {
            String sqlContent = sqlExecutorPoolService.exportTableToSQL(request);

            byte[] content = sqlContent.getBytes(StandardCharsets.UTF_8);

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
            String filename = String.format("%s_%d.sql", request.getTableName(), System.currentTimeMillis());
            headers.setContentDispositionFormData("attachment", filename);

            return ResponseEntity.ok()
                    .headers(headers)
                    .body(content);
        } catch (Exception e) {
            return ResponseEntity.badRequest().build();
        }
    }


    /**
     * 流式导出 SQL（支持大表，不会 OOM）
     */
    @PostMapping("/export/stream")
    public ResponseEntity<StreamingResponseBody> exportStream(@RequestBody ExportRequest request) {

        StreamingResponseBody responseBody = outputStream -> {
            try {
                // 设置响应头
                HttpHeaders headers = new HttpHeaders();
                String filename = String.format("%s_%d.sql", request.getTableName(), System.currentTimeMillis());
                headers.setContentType(MediaType.APPLICATION_OCTET_STREAM);
                headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");

                // 流式导出
                sqlExecutorPoolService.exportLargeTableToStream(request, outputStream);

            } catch (Exception e) {
                outputStream.write(("-- 导出失败: " + e.getMessage()).getBytes(StandardCharsets.UTF_8));
                e.printStackTrace();
            }
        };

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + request.getTableName() + "_" + System.currentTimeMillis() + ".sql\"")
                .body(responseBody);
    }

    @PostMapping("/test")
    public Map<String, Object> testConnection(@RequestBody SQLRequest request) {
        Map<String, Object> result = new HashMap<>();
        try {
            boolean connected = sqlExecutorPoolService.testConnection(request);
            result.put("success", connected);
            result.put("message", connected ? "连接成功" : "连接失败");
        } catch (Exception e) {
            result.put("success", false);
            result.put("message", e.getMessage());
        }
        return result;
    }
}
