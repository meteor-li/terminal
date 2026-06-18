package com.terminal.dto;

import lombok.Data;

@Data
public class SQLRequest {
    private String sql;
    private String dbType;
    private String host;
    private String port;
    private String database;
    private String username;
    private String password;
}
