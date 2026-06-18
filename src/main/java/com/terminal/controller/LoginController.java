package com.terminal.controller;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.util.HashMap;
import java.util.Map;

@Controller
public class LoginController {


    @Value("${auth.username}")
    private String authUsername;

    @Value("${auth.password}")
    private String authPassword;

    @Value("${auth.session-timeout:28800}")
    private int sessionTimeout;  // Session 超时时间（秒）

    @PostMapping("/api/auth/login")
    @ResponseBody
    public Map<String, Object> login(@RequestParam String username,
                                     @RequestParam String password,
                                     HttpServletRequest request) {
        Map<String, Object> result = new HashMap<>();

        if (StringUtils.isBlank(authUsername) && StringUtils.isBlank(authPassword)) {
            result.put("success", false);
            result.put("message", "没有设置登录用户");
            return result;
        }

        if (authUsername.equals(username) && authPassword.equals(password)) {
            HttpSession session = request.getSession();
            session.setAttribute("user", username);
            session.setAttribute("isLogin", true);
            session.setMaxInactiveInterval(sessionTimeout);

            result.put("success", true);
            result.put("message", "登录成功");
        } else {
            result.put("success", false);
            result.put("message", "用户名或密码错误");
        }
        return result;
    }

    @PostMapping("/api/auth/logout")
    @ResponseBody
    public Map<String, Object> logout(HttpServletRequest request) {
        HttpSession session = request.getSession();
        session.invalidate();
        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("message", "已退出登录");
        return result;
    }

    @GetMapping("/api/auth/check")
    @ResponseBody
    public Map<String, Object> checkLogin(HttpServletRequest request) {
        Map<String, Object> result = new HashMap<>();
        HttpSession session = request.getSession(false);
        boolean isLogin = session != null && session.getAttribute("isLogin") != null;
        result.put("isLogin", isLogin);
        if (isLogin) {
            result.put("username", session.getAttribute("user"));
        }
        return result;
    }
}
