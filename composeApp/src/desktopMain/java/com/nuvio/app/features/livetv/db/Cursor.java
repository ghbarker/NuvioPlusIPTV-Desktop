package com.nuvio.app.features.livetv.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

public final class Cursor implements AutoCloseable {
    private final ResultSet result;
    private final PreparedStatement statement;
    private final Connection ownedConnection;
    private final Runnable finished;

    Cursor(ResultSet result, PreparedStatement statement, Connection ownedConnection, Runnable finished) {
        this.result = result;
        this.statement = statement;
        this.ownedConnection = ownedConnection;
        this.finished = finished;
    }

    public boolean moveToNext() throws SQLException { return result.next(); }
    public boolean moveToFirst() throws SQLException { return result.next(); }
    public boolean isNull(int column) throws SQLException { return result.getObject(column + 1) == null; }
    public String getString(int column) throws SQLException { return result.getString(column + 1); }
    public long getLong(int column) throws SQLException { return result.getLong(column + 1); }
    public int getInt(int column) throws SQLException { return result.getInt(column + 1); }
    public int getColumnIndexOrThrow(String name) throws SQLException { return result.findColumn(name) - 1; }
    public int getColumnIndex(String name) throws SQLException {
        var metadata = result.getMetaData();
        for (int index = 1; index <= metadata.getColumnCount(); index++) {
            if (metadata.getColumnLabel(index).equalsIgnoreCase(name)) return index - 1;
        }
        return -1;
    }

    @Override
    public void close() throws SQLException {
        try {
            result.close();
        } finally {
            try {
                statement.close();
            } finally {
                finished.run();
                if (ownedConnection != null) ownedConnection.close();
            }
        }
    }
}
