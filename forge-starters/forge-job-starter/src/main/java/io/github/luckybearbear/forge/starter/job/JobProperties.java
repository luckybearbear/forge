package io.github.luckybearbear.forge.starter.job;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * forge.job.* 属性：{@code forge.job.enabled}（默认 <b>false</b>——库形态底座不隐式要求
 * xxl-job-admin 部署，与 yudao 的默认 true 反转）为 xxl-job 执行器的总开关；
 * 关闭时仅保留 {@code @EnableScheduling} 基线（Spring 原生 @Scheduled 任务）。
 */
@ConfigurationProperties(prefix = "forge.job")
public class JobProperties {

    /** 是否装配 xxl-job 执行器（默认 false）。 */
    private boolean enabled = false;

    /** xxl-job-admin 调度中心地址（多地址逗号分隔），如 http://127.0.0.1:8080/xxl-job-admin。 */
    private String adminAddresses;

    /** 调度中心访问令牌（须与 xxl-job-admin 侧 accessToken 一致）。 */
    private String accessToken;

    /** 执行器参数。 */
    private final Executor executor = new Executor();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getAdminAddresses() {
        return adminAddresses;
    }

    public void setAdminAddresses(String adminAddresses) {
        this.adminAddresses = adminAddresses;
    }

    public String getAccessToken() {
        return accessToken;
    }

    public void setAccessToken(String accessToken) {
        this.accessToken = accessToken;
    }

    public Executor getExecutor() {
        return executor;
    }

    /** 执行器参数：appname/ip/port/logPath/logRetentionDays（字段对齐 xxl-job XxlJobExecutor）。 */
    public static class Executor {

        /** 执行器 appname（xxl-job-admin 执行器管理里注册的 AppName）。 */
        private String appName;

        /** 执行器绑定 IP，null 时自动探测。 */
        private String ip;

        /** 执行器绑定端口，-1 表示自动选取可用端口（默认）。 */
        private int port = -1;

        /** 任务执行日志目录。 */
        private String logPath;

        /** 日志保留天数，-1 表示永久（默认 30）。 */
        private int logRetentionDays = 30;

        public String getAppName() {
            return appName;
        }

        public void setAppName(String appName) {
            this.appName = appName;
        }

        public String getIp() {
            return ip;
        }

        public void setIp(String ip) {
            this.ip = ip;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getLogPath() {
            return logPath;
        }

        public void setLogPath(String logPath) {
            this.logPath = logPath;
        }

        public int getLogRetentionDays() {
            return logRetentionDays;
        }

        public void setLogRetentionDays(int logRetentionDays) {
            this.logRetentionDays = logRetentionDays;
        }
    }
}
