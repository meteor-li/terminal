package com.terminal.interceptor;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

@Component
public class LoginInterceptor implements HandlerInterceptor {

    // 不需要拦截的路径
    private static final String[] EXCLUDE_PATHS = {
            "/login", "/login.html", "/css/", "/js/", "/fonts/",
            "/api/auth/login", "/api/auth/check", "/error"
    };

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();

        // 去掉上下文路径进行比较
        String requestPath = path;
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            requestPath = path.substring(contextPath.length());
        }

        // 检查是否是不需要拦截的路径
        for (String excludePath : EXCLUDE_PATHS) {
            if (requestPath.startsWith(excludePath)) {
                return true;
            }
        }

        HttpSession session = request.getSession(false);
        if (session != null && session.getAttribute("isLogin") != null) {
            return true;
        }

        // 重定向到登录页（需要加上上下文路径）
        response.sendRedirect(contextPath + "/login");
        return false;
    }
}