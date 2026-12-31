package dev.cxd.whoareyou;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Settings for the profile cache, read from {@code config/whoareyou.properties}.
 * The file (with comments) is created with defaults on first start.
 *
 * <ul>
 *   <li>{@code cache.expiration.enabled} - true: entries are re-checked against Mojang after
 *       {@code cache.ttl.hours}; false: cache never expires (cached UUID + skin always served).</li>
 *   <li>{@code cache.ttl.hours} - how long a cached UUID + skin is trusted.</li>
 *   <li>{@code cache.staleOnFailure} - when refreshing an expired entry fails (timeout, 429,
 *       offline), keep serving the stale cached UUID + skin instead of falling back to the
 *       offline UUID.</li>
 *   <li>{@code cache.staleRefreshRetryMinutes} - cooldown before retrying a failed refresh.</li>
 * </ul>
 *
 * Only read at startup (i.e. on {@code MojangProfileService.init}); restart the server after editing.
 */
public final class WhoAreYouConfig {
    private static final Logger LOGGER = LoggerFactory.getLogger("WhoAreYou");

    public static final String FILE_NAME = "whoareyou.properties";

    public static volatile boolean cacheExpiryEnabled = true;
    public static volatile long cacheTtlMs = 24L * 60 * 60 * 1000;
    public static volatile boolean staleOnFailure = true;
    public static volatile long staleRefreshRetryMs = 5L * 60 * 1000;

    private static final String DEFAULT_FILE =
            "# WhoAreYou configuration\n"
            + "# 修改后重启服务端生效。 / Restart the server after editing.\n"
            + "\n"
            + "# 是否让缓存过期：\n"
            + "#   true  = 缓存到期后重新向 Mojang 校验 UUID 和皮肤；\n"
            + "#   false = 缓存永不过期，命中后一直使用缓存里的 UUID 和皮肤，不再联网刷新。\n"
            + "# Whether cached profiles expire:\n"
            + "#   true  = re-check against Mojang after cache.ttl.hours;\n"
            + "#   false = cache never expires (cached UUID + skin are always served).\n"
            + "# 注意：非正版名的负缓存仍按 1 小时过期。 / Negative cache (non-premium names) still expires after 1 h.\n"
            + "cache.expiration.enabled=true\n"
            + "\n"
            + "# 缓存有效期（小时），默认 24。 / Cache lifetime in hours (default 24).\n"
            + "cache.ttl.hours=24\n"
            + "\n"
            + "# 缓存过期后若刷新失败（连接超时 / 被限流 / 无网络），是否继续使用旧缓存登录：\n"
            + "#   true  = 先用旧缓存里的真实 UUID + 皮肤（不阻塞登录），后台再尝试刷新；\n"
            + "#   false = 丢弃过期条目并退回离线 UUID（旧行为）。\n"
            + "# Keep serving the stale cached UUID + skin when refreshing an expired entry fails.\n"
            + "cache.staleOnFailure=true\n"
            + "\n"
            + "# 后台刷新失败后，间隔多少分钟再试，默认 5。 / Minutes to wait before retrying a failed refresh.\n"
            + "cache.staleRefreshRetryMinutes=5\n";

    private WhoAreYouConfig() {
    }

    static synchronized void load(Path configDir) {
        if (configDir == null) {
            return;
        }
        Path file = configDir.resolve(FILE_NAME);
        try {
            if (!Files.isRegularFile(file)) {
                Files.createDirectories(configDir);
                Files.write(file, DEFAULT_FILE.getBytes(StandardCharsets.UTF_8));
                LOGGER.info("[WhoAreYou] Created default config {}", file);
            }
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(r);
            }
            cacheExpiryEnabled = parseBool(p, "cache.expiration.enabled", true);
            staleOnFailure = parseBool(p, "cache.staleOnFailure", true);
            double hours = parsePositiveDouble(p, "cache.ttl.hours", 24.0);
            double minutes = parsePositiveDouble(p, "cache.staleRefreshRetryMinutes", 5.0);
            cacheTtlMs = (long) (hours * 60.0 * 60.0 * 1000.0);
            staleRefreshRetryMs = (long) (minutes * 60.0 * 1000.0);
            LOGGER.info("[WhoAreYou] Config: cacheExpiration={}, cacheTtlHours={}, staleOnFailure={}, staleRefreshRetryMinutes={}",
                    cacheExpiryEnabled, hours, staleOnFailure, minutes);
        } catch (Exception e) {
            LOGGER.warn("[WhoAreYou] Could not read config {} ({}); using defaults", file, e.toString());
        }
    }

    private static boolean parseBool(Properties p, String key, boolean def) {
        String v = p.getProperty(key);
        if (v == null) {
            return def;
        }
        String t = v.trim();
        if (t.equalsIgnoreCase("true")) {
            return true;
        }
        if (t.equalsIgnoreCase("false")) {
            return false;
        }
        LOGGER.warn("[WhoAreYou] Config {} has invalid value '{}' (expected true/false); using {}", key, v, def);
        return def;
    }

    private static double parsePositiveDouble(Properties p, String key, double def) {
        String v = p.getProperty(key);
        if (v == null) {
            return def;
        }
        try {
            double d = Double.parseDouble(v.trim());
            if (d > 0 && Double.isFinite(d)) {
                return d;
            }
        } catch (NumberFormatException ignored) {
        }
        LOGGER.warn("[WhoAreYou] Config {} has invalid value '{}' (expected a positive number); using {}", key, v, def);
        return def;
    }
}
