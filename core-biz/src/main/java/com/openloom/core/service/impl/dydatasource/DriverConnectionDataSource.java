package com.openloom.core.service.impl.dydatasource;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * 自定义驱动连接数据源：把隔离类加载器加载的 {@link Driver} 包装成标准 DataSource。
 * <p>HikariCP 在 {@code config.getDataSource() != null} 时完全跳过内部 DriverDataSource 与
 * {@code setDriverClassName} 的立即实例化校验，因此自定义驱动必须走本包装而非 {@code DriverManager}。</p>
 * <p>同一驱动条目共享一个 Driver 实例（{@code Driver#connect} 线程安全）。</p>
 */
public class DriverConnectionDataSource implements DataSource {
    private final Long driverId;
    private final Driver driver;
    private final String url;
    private final String defaultUsername;
    private final String defaultPassword;

    private volatile int loginTimeout;
    private volatile PrintWriter logWriter;

    /**
     * @param driverId        驱动ID（数据源启停一致性比较用）
     * @param driver          驱动实例
     * @param url             JDBC 连接地址
     * @param defaultUsername 默认账号（Hikari 未传时使用）
     * @param defaultPassword 默认密码（Hikari 未传时使用）
     */
    public DriverConnectionDataSource(Long driverId, Driver driver, String url,
                                      String defaultUsername, String defaultPassword) {
        this.driverId = driverId;
        this.driver = driver;
        this.url = url;
        this.defaultUsername = defaultUsername;
        this.defaultPassword = defaultPassword;
    }

    /**
     * 该连接源使用的驱动ID
     *
     * @return 驱动ID
     */
    public Long driverId() {
        return driverId;
    }

    /**
     * 该连接源使用的驱动实例
     *
     * @return 驱动实例
     */
    public Driver driver() {
        return driver;
    }

    @Override
    public Connection getConnection() throws SQLException {
        return getConnection(defaultUsername, defaultPassword);
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        Properties props = new Properties();
        String user = username != null ? username : defaultUsername;
        String pwd = password != null ? password : defaultPassword;
        if (user != null) {
            props.setProperty("user", user);
        }
        if (pwd != null) {
            props.setProperty("password", pwd);
        }
        Connection connection = driver.connect(url, props);
        if (connection == null) {
            throw new SQLException("驱动[" + driver.getClass().getName() + "]不支持连接地址: " + url);
        }
        return connection;
    }

    @Override
    public PrintWriter getLogWriter() {
        return logWriter;
    }

    @Override
    public void setLogWriter(PrintWriter out) {
        this.logWriter = out;
    }

    @Override
    public void setLoginTimeout(int seconds) {
        this.loginTimeout = seconds;
    }

    @Override
    public int getLoginTimeout() {
        return loginTimeout;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
        throw new SQLFeatureNotSupportedException();
    }

    @Override
    public <T> T unwrap(Class<T> iface) throws SQLException {
        if (iface.isInstance(this)) {
            return iface.cast(this);
        }
        throw new SQLException("无法转换到 " + iface.getName());
    }

    @Override
    public boolean isWrapperFor(Class<?> iface) {
        return iface.isInstance(this);
    }
}
