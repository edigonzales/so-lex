package ch.so.agi.solex.mcp;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.*;

record Database(String url, String user, String password, String schema) {
    Connection open() throws SQLException {
        var db = DriverManager.getConnection(url, user, password);
        try {
            db.setReadOnly(true);
            db.setSchema(schema);
            if (!schema.equals(db.getSchema())) throw new SQLException("Missing schema");
            return db;
        } catch (SQLException e) {
            db.close();
            throw e;
        }
    }

    static String sql(String name) throws IOException {
        try (var input = Database.class.getResourceAsStream("/sql/" + name + ".sql")) {
            if (input == null) throw new IOException("Missing query " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
