package dev.cxd.whoareyou;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Resolves a username to its real Mojang profile (UUID + skin textures) and
 * caches BOTH together, so a cached login needs zero network requests.
 *
 * Cache entries (in memory + config/whoareyou-cache.json, survives restarts):
 *   uuid            - real Mojang UUID (v4); null = negative cache ("not a premium name")
 *   texturesValue / texturesSignature - the signed "textures" property = the skin itself
 *   expiresAt       - when the whole entry must be re-resolved from Mojang
 *   texturesExpiresAt / nextTexturesRetryAt - independent lifecycle for the skin part:
 *       a cached UUID whose skin part failed to download is retried after a short delay
 *       without redoing the UUID lookup; a cached skin is served straight from disk.
 *   nextRefreshAt   - stale entry: don't try to refresh again before this timestamp.
 *
 * Expired entries (see WhoAreYouConfig):
 *   cache.expiration.enabled=true  + cache.staleOnFailure=true (default)
 *       -> the stale UUID + skin are served IMMEDIATELY (login never blocks on the network)
 *          while a single background worker tries to refresh them. If the refresh fails
 *          (timeout / 429 / offline) the stale entry stays in use and the retry is delayed
 *          by cache.staleRefreshRetryMinutes.
 *   cache.expiration.enabled=true  + cache.staleOnFailure=false
 *       -> old behaviour: the entry is dropped and a synchronous lookup is attempted;
 *          on failure the caller falls back to the offline UUID.
 *   cache.expiration.enabled=false
 *       -> the cache never expires: cached UUID + skin are always served as-is, no network.
 *
 * Ported from WhoAmI by Calyren (CC0-1.0), with skin + cache added.
 */
public final class MojangProfileService {
    private static final Logger LOGGER = LoggerFactory.getLogger("WhoAreYou");
    private static final Pattern VALID_NAME = Pattern.compile("^[A-Za-z0-9_]{3,16}$");

    private static final String NAME_LOOKUP = "https://api.minecraftservices.com/minecraft/profile/lookup/name/";
    private static final String NAME_LOOKUP_LEGACY = "https://api.mojang.com/users/profiles/minecraft/";
    private static final String SESSION_PROFILE = "https://sessionserver.mojang.com/session/minecraft/profile/";

    private static final long MISS_TTL_MS = 60L * 60 * 1000;            // "not a premium name" cache: 1h
    private static final long TEXTURE_RETRY_MS = 5L * 60 * 1000;        // retry a failed skin fetch after 5 min
    private static final long FAIL_BACKOFF_MS = 30L * 1000;             // after a network failure, skip API for 30s
    private static final int CONNECT_TIMEOUT_MS = 3000;
    private static final int READ_TIMEOUT_MS = 4000;

    /** Immutable cached lookup result. uuid == null means "definitely no premium account with this name". */
    public static final class Entry {
        public final String uuid;
        public final String texturesValue;
        public final String texturesSignature;
        public final long expiresAt;
        public final long texturesExpiresAt;
        public final long nextTexturesRetryAt;
        public final long nextRefreshAt;

        Entry(String uuid, String texturesValue, String texturesSignature,
              long expiresAt, long texturesExpiresAt, long nextTexturesRetryAt, long nextRefreshAt) {
            this.uuid = uuid;
            this.texturesValue = texturesValue;
            this.texturesSignature = texturesSignature;
            this.expiresAt = expiresAt;
            this.texturesExpiresAt = texturesExpiresAt;
            this.nextTexturesRetryAt = nextTexturesRetryAt;
            this.nextRefreshAt = nextRefreshAt;
        }
    }

    private static final Map<String, Entry> CACHE = new ConcurrentHashMap<>();
    private static volatile Path cacheFile;
    private static volatile boolean loaded;
    private static volatile long backoffUntil;

    /** Single daemon worker for background refreshes of expired (stale) entries. */
    private static final ExecutorService REFRESH_WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "WhoAreYou-CacheRefresh");
        t.setDaemon(true);
        return t;
    });

    private MojangProfileService() {
    }

    /** Called once from the mod constructor. Safe to call with a null directory (cache stays in memory). */
    public static void init(Path configDir) {
        if (configDir != null) {
            WhoAreYouConfig.load(configDir);
            cacheFile = configDir.resolve("whoareyou-cache.json");
        }
        ensureLoaded();
    }

    /**
     * Looks up a username (cached: UUID and skin together).
     * Returns null when the name has no premium account, is invalid, or the lookup failed
     * (callers then keep the offline UUID).
     */
    public static Entry resolve(String username) {
        if (username == null || !VALID_NAME.matcher(username).matches()) {
            return null;
        }
        String key = username.toLowerCase(Locale.ROOT);
        ensureLoaded();
        long now = System.currentTimeMillis();

        Entry cached = CACHE.get(key);

        // Negative cache ("not a premium name") always expires after MISS_TTL_MS, even when
        // cache expiration is disabled, so a newly purchased premium name is picked up later.
        if (cached != null && cached.uuid == null) {
            if (cached.expiresAt > now) {
                return null;
            }
            CACHE.remove(key, cached);
            cached = null;
        }

        if (cached != null) {
            if (!WhoAreYouConfig.cacheExpiryEnabled) {
                // Expiration disabled: serve the cached UUID + skin forever, never hit the network.
                return cached;
            }
            if (cached.expiresAt > now) {
                // Fresh UUID hit: the skin part comes from the cache too; at most a cheap skin-only retry.
                return refreshTexturesIfNeeded(key, cached, now);
            }
            if (WhoAreYouConfig.staleOnFailure) {
                // Expired, but we have a usable UUID + skin: serve it right away and refresh in
                // the background, so a flaky Mojang API can never block or break a login.
                scheduleStaleRefresh(key, username, cached, now);
                return cached;
            }
            // staleOnFailure disabled: drop the entry and look up synchronously (old behaviour).
            CACHE.remove(key, cached);
        }

        if (now < backoffUntil) {
            return null;
        }
        return lookupFresh(key, username, now, null);
    }

    /**
     * Synchronous lookup for names without a stale entry. On network failure returns null
     * (caller keeps the offline UUID). When {@code staleForSkin} is given and the session
     * server fails, its cached skin is carried over instead of dropping the skin.
     */
    private static Entry lookupFresh(String key, String username, long now, Entry staleForSkin) {
        String rawId = lookupUuid(username);
        if (rawId == null) {
            backoffUntil = System.currentTimeMillis() + FAIL_BACKOFF_MS;
            return null;
        }
        if (rawId.isEmpty()) {
            put(key, new Entry(null, null, null, now + MISS_TTL_MS, 0L, 0L, 0L));
            LOGGER.info("[WhoAreYou] '{}' is not a premium name - keeping offline UUID", username);
            return null;
        }

        UUID uuid;
        try {
            uuid = parseUuid(rawId);
        } catch (Exception e) {
            LOGGER.warn("[WhoAreYou] Bad UUID '{}' for '{}': {}", rawId, username, e.toString());
            return null;
        }

        String[] textures = fetchTextures(uuid);
        boolean reusedSkin = false;
        if (textures == null && staleForSkin != null && staleForSkin.texturesValue != null) {
            textures = new String[]{staleForSkin.texturesValue, staleForSkin.texturesSignature};
            reusedSkin = true;
        }
        long ttl = WhoAreYouConfig.cacheTtlMs;
        Entry entry = new Entry(
                uuid.toString(),
                textures != null ? textures[0] : null,
                textures != null ? textures[1] : null,
                now + ttl,
                textures != null ? (reusedSkin ? 0L : now + ttl) : 0L,
                textures != null ? (reusedSkin ? now + TEXTURE_RETRY_MS : 0L) : now + TEXTURE_RETRY_MS,
                0L);
        put(key, entry);
        if (reusedSkin) {
            LOGGER.info("[WhoAreYou] Resolved real UUID for '{}': {} (session server unavailable, kept cached skin; retry skin in {} min)",
                    username, uuid, TEXTURE_RETRY_MS / 60000);
        } else {
            LOGGER.info("[WhoAreYou] Resolved real UUID for '{}': {}{}", username, uuid,
                    textures != null ? " (skin cached)" : " (skin not available, will retry)");
        }
        return entry;
    }

    /**
     * For an expired entry with staleOnFailure enabled: reserve a refresh (persisted
     * nextRefreshAt acts as a cooldown and prevents duplicate workers) and let a background
     * thread re-check Mojang. The caller serves the stale entry immediately either way.
     */
    private static void scheduleStaleRefresh(String key, String username, Entry cached, long now) {
        if (now < backoffUntil || now < cached.nextRefreshAt) {
            return;
        }
        long retryAt = now + WhoAreYouConfig.staleRefreshRetryMs;
        Entry reserved = new Entry(cached.uuid, cached.texturesValue, cached.texturesSignature,
                cached.expiresAt, cached.texturesExpiresAt, cached.nextTexturesRetryAt, retryAt);
        if (!CACHE.replace(key, cached, reserved)) {
            return;
        }
        saveCache();
        LOGGER.info("[WhoAreYou] Cache expired for '{}' - serving cached UUID/skin now, refreshing in background", username);
        REFRESH_WORKER.submit(() -> refreshExpired(key, username, reserved));
    }

    private static void refreshExpired(String key, String username, Entry stale) {
        try {
            long now = System.currentTimeMillis();
            String rawId = lookupUuid(username);
            if (rawId == null) {
                backoffUntil = System.currentTimeMillis() + FAIL_BACKOFF_MS;
                LOGGER.warn("[WhoAreYou] Could not refresh expired cache for '{}' - keeping stale UUID/skin, next try in {} min",
                        username, WhoAreYouConfig.staleRefreshRetryMs / 60000);
                return; // reserved nextRefreshAt stays, so the retry is delayed instead of blocking logins
            }
            if (rawId.isEmpty()) {
                put(key, new Entry(null, null, null, now + MISS_TTL_MS, 0L, 0L, 0L));
                LOGGER.info("[WhoAreYou] '{}' is not a premium name anymore - dropped stale cache entry", username);
                return;
            }
            UUID uuid;
            try {
                uuid = parseUuid(rawId);
            } catch (Exception e) {
                LOGGER.warn("[WhoAreYou] Bad UUID '{}' for '{}': {}", rawId, username, e.toString());
                return;
            }

            String[] textures = fetchTextures(uuid);
            boolean reusedSkin = false;
            if (textures == null && stale.texturesValue != null) {
                textures = new String[]{stale.texturesValue, stale.texturesSignature};
                reusedSkin = true;
            }
            long ttl = WhoAreYouConfig.cacheTtlMs;
            Entry fresh = new Entry(
                    uuid.toString(),
                    textures != null ? textures[0] : null,
                    textures != null ? textures[1] : null,
                    now + ttl,
                    textures != null ? (reusedSkin ? 0L : now + ttl) : 0L,
                    textures != null ? (reusedSkin ? now + TEXTURE_RETRY_MS : 0L) : now + TEXTURE_RETRY_MS,
                    0L);
            put(key, fresh);
            if (reusedSkin) {
                LOGGER.info("[WhoAreYou] Refreshed real UUID for '{}': {} (session server unavailable, kept cached skin; retry skin in {} min)",
                        username, uuid, TEXTURE_RETRY_MS / 60000);
            } else {
                LOGGER.info("[WhoAreYou] Refreshed cached profile for '{}': {}{}", username, uuid,
                        textures != null ? " (skin cached)" : " (skin not available, will retry)");
            }
        } catch (Throwable t) {
            LOGGER.warn("[WhoAreYou] Background refresh failed for '{}': {}", username, t.toString());
        }
    }

    /**
     * For a cached UUID: if the skin part is missing/expired, try to fetch ONLY the textures.
     * The UUID is never re-looked-up here. If the retry fails, the entry is served as-is
     * (real UUID, no skin) and the next retry is scheduled.
     */
    private static Entry refreshTexturesIfNeeded(String key, Entry cached, long now) {
        boolean skinUsable = cached.texturesValue != null && cached.texturesExpiresAt > now;
        if (skinUsable || now < cached.nextTexturesRetryAt) {
            return cached;
        }
        UUID uuid;
        try {
            uuid = UUID.fromString(cached.uuid);
        } catch (Exception e) {
            return cached;
        }
        String[] textures = fetchTextures(uuid);
        if (textures != null) {
            Entry updated = new Entry(cached.uuid, textures[0], textures[1],
                    cached.expiresAt, now + WhoAreYouConfig.cacheTtlMs, 0L, 0L);
            put(key, updated);
            LOGGER.info("[WhoAreYou] Skin cached for '{}' {}", key, uuid);
            return updated;
        }
        // Keep serving the cached UUID; retry the skin later.
        Entry updated = new Entry(cached.uuid, cached.texturesValue, cached.texturesSignature,
                cached.expiresAt, cached.texturesExpiresAt, now + TEXTURE_RETRY_MS, 0L);
        CACHE.put(key, updated);
        return updated;
    }

    private static void put(String key, Entry entry) {
        CACHE.put(key, entry);
        saveCache();
    }

    /** @return raw 32-hex UUID, "" when Mojang says the name does not exist, or null on lookup failure. */
    private static String lookupUuid(String name) {
        HttpResult r = get(NAME_LOOKUP + name);
        if (r.code == 200) {
            String id = parseId(r.body);
            if (id != null) {
                return id;
            }
        } else if (r.code == 404 || r.code == 204) {
            return "";
        } else if (r.code == 429) {
            LOGGER.warn("[WhoAreYou] Mojang lookup rate-limited (429); profile refresh skipped");
            return null;
        }

        // Primary endpoint failed (5xx / unexpected / unparsable) - try the legacy endpoint once.
        HttpResult legacy = get(NAME_LOOKUP_LEGACY + name);
        if (legacy.code == 200) {
            String id = parseId(legacy.body);
            if (id != null) {
                return id;
            }
        } else if (legacy.code == 404 || legacy.code == 204) {
            return "";
        } else if (legacy.code == 429) {
            LOGGER.warn("[WhoAreYou] Mojang lookup rate-limited (429); profile refresh skipped");
            return null;
        }
        LOGGER.warn("[WhoAreYou] UUID lookup failed for '{}' (primary={}, legacy={})", name, r.code, legacy.code);
        return null;
    }

    /** @return {value, signature-or-null} or null. Signature may be absent on newer session responses. */
    private static String[] fetchTextures(UUID uuid) {
        HttpResult r = get(SESSION_PROFILE + uuid.toString().replace("-", ""));
        if (r.code != 200 || r.body == null) {
            return null;
        }
        try {
            JsonObject root = JsonParser.parseString(r.body).getAsJsonObject();
            JsonArray props = root.getAsJsonArray("properties");
            if (props == null) {
                return null;
            }
            for (JsonElement el : props) {
                if (!el.isJsonObject()) {
                    continue;
                }
                JsonObject p = el.getAsJsonObject();
                if (p.has("name") && "textures".equals(p.get("name").getAsString()) && p.has("value")) {
                    String value = p.get("value").getAsString();
                    String signature = (p.has("signature") && !p.get("signature").isJsonNull())
                            ? p.get("signature").getAsString() : null;
                    return new String[]{value, signature};
                }
            }
        } catch (Exception e) {
            LOGGER.debug("[WhoAreYou] Could not parse skin response: {}", e.toString());
        }
        return null;
    }

    private static String parseId(String body) {
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            if (json.has("id") && !json.get("id").isJsonNull()) {
                return json.get("id").getAsString();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static UUID parseUuid(String raw) {
        String trimmed = raw.trim();
        if (trimmed.length() == 32) {
            trimmed = trimmed.replaceFirst("(.{8})(.{4})(.{4})(.{4})(.{12})", "$1-$2-$3-$4-$5");
        }
        return UUID.fromString(trimmed);
    }

    // ------------------------------------------------------------------ HTTP

    private static final class HttpResult {
        final int code;
        final String body;

        HttpResult(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    private static HttpResult get(String url) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "WhoAreYou-Port/1.1 (Forge/NeoForge)");
            int code = conn.getResponseCode();
            if (code != 200) {
                drain(conn);
                return new HttpResult(code, null);
            }
            InputStream in = conn.getInputStream();
            if ("gzip".equalsIgnoreCase(conn.getContentEncoding())) {
                in = new GZIPInputStream(in);
            }
            String body;
            try (InputStream stream = in) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = stream.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                body = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            return new HttpResult(code, body);
        } catch (Exception e) {
            LOGGER.debug("[WhoAreYou] Request failed ({}): {}", url, e.toString());
            return new HttpResult(-1, null);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void drain(HttpURLConnection conn) {
        try (InputStream err = conn.getErrorStream()) {
            if (err != null) {
                byte[] buf = new byte[512];
                while (err.read(buf) >= 0) {
                    // discard
                }
            }
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ disk cache

    private static void ensureLoaded() {
        if (loaded) {
            return;
        }
        synchronized (MojangProfileService.class) {
            if (loaded) {
                return;
            }
            loaded = true;
            Path file = cacheFile;
            if (file == null || !Files.isRegularFile(file)) {
                return;
            }
            try {
                String text = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
                JsonObject root = JsonParser.parseString(text).getAsJsonObject();
                if (root.has("entries") && root.get("entries").isJsonObject()) {
                    JsonObject entries = root.getAsJsonObject("entries");
                    for (Map.Entry<String, JsonElement> e : entries.entrySet()) {
                        try {
                            JsonObject o = e.getValue().getAsJsonObject();
                            String uuid = str(o, "uuid");
                            String val = str(o, "texturesValue");
                            String sig = str(o, "texturesSignature");
                            long exp = o.has("expiresAt") ? o.get("expiresAt").getAsLong() : 0L;
                            long texExp = o.has("texturesExpiresAt") ? o.get("texturesExpiresAt").getAsLong()
                                    : (val != null ? exp : 0L);
                            long nextRetry = o.has("nextTexturesRetryAt") ? o.get("nextTexturesRetryAt").getAsLong() : 0L;
                            long nextRefresh = o.has("nextRefreshAt") ? o.get("nextRefreshAt").getAsLong() : 0L;
                            // Expired entries are kept on purpose: they are served stale when the
                            // network is down (cache.staleOnFailure) or when expiration is disabled.
                            CACHE.put(e.getKey(), new Entry(uuid, val, sig, exp, texExp, nextRetry, nextRefresh));
                        } catch (Exception ignored) {
                        }
                    }
                }
            } catch (Exception e) {
                LOGGER.warn("[WhoAreYou] Could not read cache file {}: {}", file, e.toString());
            }
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }

    private static synchronized void saveCache() {
        Path file = cacheFile;
        if (file == null) {
            return;
        }
        try {
            JsonObject entries = new JsonObject();
            for (Map.Entry<String, Entry> e : CACHE.entrySet()) {
                Entry v = e.getValue();
                JsonObject o = new JsonObject();
                if (v.uuid != null) {
                    o.addProperty("uuid", v.uuid);
                }
                if (v.texturesValue != null) {
                    o.addProperty("texturesValue", v.texturesValue);
                }
                if (v.texturesSignature != null) {
                    o.addProperty("texturesSignature", v.texturesSignature);
                }
                o.addProperty("expiresAt", v.expiresAt);
                o.addProperty("texturesExpiresAt", v.texturesExpiresAt);
                o.addProperty("nextTexturesRetryAt", v.nextTexturesRetryAt);
                o.addProperty("nextRefreshAt", v.nextRefreshAt);
                entries.add(e.getKey(), o);
            }
            JsonObject root = new JsonObject();
            root.addProperty("version", 2);
            root.add("entries", entries);

            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Path tmp = file.resolveSibling(file.getFileName().toString() + ".tmp");
            Files.write(tmp, root.toString().getBytes(StandardCharsets.UTF_8));
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicFailed) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            LOGGER.warn("[WhoAreYou] Could not write cache file {}: {}", file, e.toString());
        }
    }
}
