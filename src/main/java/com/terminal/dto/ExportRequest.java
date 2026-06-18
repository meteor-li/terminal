package com.terminal.dto;

import lombok.Data;

@Data
public class ExportRequest {
    private String tableName;
    private String dbType;
    private String host;
    private String port;
    private String database;
    private String username;
    private String password;
    private boolean includeDropTable;  // 是否包含 DROP TABLE
    private boolean includeCreateTable; // 是否包含建表语句

    // 新增：导出条件
    private String whereCondition;  // WHERE 条件，如 "id > 1000 AND status = 1"
    private String orderBy;         // 排序，如 "id ASC"
    private int limit;              // 限制行数，0 表示无限制
    private int batchSize = 1000;   // 每批导出行数
}
