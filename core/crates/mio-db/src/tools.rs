use crate::entities::now_ms;
use crate::DbError;
use mio_model::{McpServer, McpTransport, SessionPermission};
use rusqlite::{params, Connection, OptionalExtension};

// ---- MCP Server CRUD ----

pub fn list_mcp_servers(conn: &Connection) -> Result<Vec<McpServer>, DbError> {
    let mut stmt = conn.prepare(
        "SELECT id, name, transport, url, command, args, headers_json, enabled
         FROM mcp_server ORDER BY sort_order ASC, created_at ASC",
    )?;
    let rows = stmt.query_map([], map_mcp_server)?;
    rows.collect::<Result<Vec<_>, _>>().map_err(Into::into)
}

pub fn get_mcp_server(conn: &Connection, id: &str) -> Result<Option<McpServer>, DbError> {
    conn.query_row(
        "SELECT id, name, transport, url, command, args, headers_json, enabled
         FROM mcp_server WHERE id = ?1",
        params![id],
        map_mcp_server,
    )
    .optional()
    .map_err(Into::into)
}

pub fn upsert_mcp_server(conn: &Connection, server: &McpServer) -> Result<(), DbError> {
    let now = now_ms();
    let args_json = serde_json::to_string(&server.args).unwrap_or_else(|_| "[]".into());
    conn.execute(
        "INSERT INTO mcp_server (id, name, transport, url, command, args, headers_json, enabled, sort_order, created_at, updated_at)
         VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, 0, ?9, ?9)
         ON CONFLICT(id) DO UPDATE SET
            name=excluded.name,
            transport=excluded.transport,
            url=excluded.url,
            command=excluded.command,
            args=excluded.args,
            headers_json=excluded.headers_json,
            enabled=excluded.enabled,
            updated_at=excluded.updated_at",
        params![
            server.id,
            server.name,
            server.transport.as_db_str(),
            server.url,
            server.command,
            args_json,
            server.headers_json,
            i64::from(server.enabled),
            now,
        ],
    )?;
    Ok(())
}

pub fn delete_mcp_server(conn: &Connection, id: &str) -> Result<(), DbError> {
    conn.execute("DELETE FROM mcp_server WHERE id = ?1", params![id])?;
    Ok(())
}

fn map_mcp_server(r: &rusqlite::Row<'_>) -> rusqlite::Result<McpServer> {
    let transport_raw: String = r.get(2)?;
    let args_raw: String = r.get(5)?;
    let args: Vec<String> = serde_json::from_str(&args_raw).unwrap_or_default();
    Ok(McpServer {
        id: r.get(0)?,
        name: r.get(1)?,
        transport: McpTransport::parse_db(&transport_raw),
        url: r.get(3)?,
        command: r.get(4)?,
        args,
        headers_json: r.get(6)?,
        enabled: r.get::<_, i64>(7)? != 0,
    })
}

// ---- Session Permission Persistence ----

pub fn get_session_permission(
    conn: &Connection,
    session_id: &str,
) -> Result<SessionPermission, DbError> {
    let raw: Option<String> = conn
        .query_row(
            "SELECT mode FROM session_permission WHERE session_id = ?1",
            params![session_id],
            |r| r.get(0),
        )
        .optional()?;
    Ok(raw
        .as_deref()
        .map(SessionPermission::parse_db)
        .unwrap_or(SessionPermission::Guarded))
}

pub fn set_session_permission(
    conn: &Connection,
    session_id: &str,
    mode: SessionPermission,
    grant_id: Option<&str>,
) -> Result<(), DbError> {
    let now = now_ms();
    let effective_grant = match grant_id.map(str::trim).filter(|s| !s.is_empty()) {
        Some(g) => g.to_string(),
        None if mode == SessionPermission::Full => uuid::Uuid::new_v4().to_string(),
        None => String::new(),
    };
    conn.execute(
        "INSERT INTO session_permission (session_id, mode, grant_id, updated_at)
         VALUES (?1, ?2, ?3, ?4)
         ON CONFLICT(session_id) DO UPDATE SET
            mode=excluded.mode,
            grant_id=excluded.grant_id,
            updated_at=excluded.updated_at",
        params![session_id, mode.as_db_str(), effective_grant, now],
    )?;
    Ok(())
}
