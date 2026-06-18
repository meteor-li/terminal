package com.terminal.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 首页
 */
@Controller
@CrossOrigin(origins = "*")
public class IndexController {

    @GetMapping("/login")
    public String login() {
        return "login";
    }

    @GetMapping("/")
    public String index() {
        return "index";
    }

    /**
     * Linux终端
     */
    @GetMapping("/terminal")
    public String terminal() {
        return "terminal";
    }

    /**
     * SSH终端
     */
    @GetMapping("/ssh")
    public String ssh() {
        return "ssh";
    }

    /**
     * sftp
     */
    @GetMapping("/sftp")
    public String sftp() {
        return "sftp";
    }

    /**
     * sql控制台（导出）
     */
    @GetMapping("/sql")
    public String sql() {
        return "sql";
    }

    /**
     * sql控制台
     */
    @GetMapping("/sqlDefault")
    public String sqlDefault() {
        return "sqlDefault";
    }

    /**
     * 文件服务器
     */
    @GetMapping("/file")
    public String file() {
        return "file";
    }

    @GetMapping("/fileAll")
    public String fileAll() {
        return "fileAll";
    }

    /**
     * 端口代理管理器
     */
    @GetMapping("/proxy")
    public String proxy() {
        return "proxy";
    }

    /**
     * 监控仪表盘
     */
    @GetMapping("/monitor")
    public String monitor() {
        return "monitor";
    }

    /**
     * 日志查看器
     */
    @GetMapping("/logs")
    public String logs() {
        return "logs";
    }
}
