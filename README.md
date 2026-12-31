# WhoAreYou

**简体中文** | [English](#english)

> 适用于 Minecraft 1.18.2 / 1.19.2 / 1.20.1（Forge）与 1.21.1（NeoForge）的纯服务端模组：  
> 在离线模式服务器上，为正版用户名自动还原真实的 Mojang UUID 与正版皮肤，并自带本地缓存。

移植自 [WhoAmI](https://modrinth.com/mod/who-am-i)（作者 Calyren / CalinXD，原仓库  
[Calyren/offline-uuids-1.20.1](https://github.com/Calyren/offline-uuids-1.20.1)，CC0-1.0）。

本分支以 **WhoAreYou** 名义发布（mod id `whoareyou`，包名 `dev.cxd.whoareyou`），避免与原版的  
mod id `whoami` 冲突，可直接替换原版 WhoAmI 使用。

## 制作缘由

做这个 mod，最初是因为看到「自定义局域网联机」mod 里有 **离线登录 + UUID 修复** 这种模式：它解决了两个实际痛点——

- 正版登录经常连不上正版验证服务器，进不了游戏；
- 改用离线登录后，又得额外加载皮肤补丁才能显示正版皮肤。

但这类功能在服务器端大多以**插件**形式存在；少数能用的 **mod 也要求客户端同时安装**，纯服务端开服并不方便。

最近靠 AI 帮忙找到了 [WhoAmI](https://modrinth.com/mod/who-am-i) 这个**纯服务端** mod，但它有两个短板：**不能拉取皮肤数据**，也**没有缓存功能**，而且**只支持 1.21 的 NeoForge 和 Fabric 版本**。于是用 AI 做了这个优化版，并补齐了 1.18～1.20.1 的 Forge 版本。

## 相比原版 WhoAmI 的改进

原版只通过 `api.mojang.com` 把离线（v3）UUID 换成真实 Mojang UUID，超时 5 秒、没有缓存。本版保留这一行为，并新增：

- **皮肤注入** —— 同时从 `sessionserver.mojang.com` 拉取 `textures` 属性并挂到玩家档案上，离线服里正版用户名也能显示正版皮肤。
- **UUID + 皮肤一起缓存** —— 落盘到 `config/whoareyou-cache.json`，命中缓存的登录**不发任何网络请求**；皮肤有独立重试逻辑（皮肤下载失败后 5 分钟只重试皮肤，不重查 UUID）。
- 更稳的查询链路（优先 `api.minecraftservices.com`，回退 `api.mojang.com`）、更短的连接/读取超时（3 秒 / 4 秒）、失败退避、非正版名负缓存 1 小时，任何异常都会干净地回退到离线 UUID。
- **缓存过期可配置** —— `config/whoareyou.properties` 里可一键关闭缓存过期（缓存永不过期、完全不再联网），也可设置有效期、以及过期后刷新失败时是否继续用旧缓存（默认开启，**登录永远不会被网络超时卡住**）。

## 下载

发布包见本仓库的 [Releases](../../releases) 页面：

| 文件                                    | MC 版本  | 加载器             | Java |
| ------------------------------------- | ------ | --------------- | ---- |
| `whoareyou-forge-1.18.2-1.2.0.jar`    | 1.18.2 | Forge 40.x      | 17   |
| `whoareyou-forge-1.19.2-1.2.0.jar`    | 1.19.2 | Forge 43.x      | 17   |
| `whoareyou-forge-1.20.1-1.2.0.jar`    | 1.20.1 | Forge 47.x      | 17   |
| `whoareyou-neoforge-1.21.1-1.2.0.jar` | 1.21.1 | NeoForge 21.1.x | 21   |

**仅需服务端安装**，玩家客户端不需要装任何东西。

## 安装

1. 把对应 MC 版本的 jar 放进服务端的 `mods/` 目录。
2. 确认服务端处于离线模式：`server.properties` 里 `online-mode=false`。
3. 重启服务端。正版用户名首次进服时，日志会输出：  
   `[WhoAreYou] Resolved real UUID for 'Name': <uuid> (skin cached)`  
   非正版用户名则保持原本的离线 UUID。

如果服务端里还留着原版 WhoAmI 的 jar，请先删掉——两个 mod 都会改写登录档案，且会各自去查 Mojang。

## 配置

首次启动会在 `config/` 下生成 `whoareyou.properties`（带中英文注释，改完重启服务端生效）：

| 配置项 | 默认 | 说明 |
|---|---|---|
| `cache.expiration.enabled` | `true` | `true`：缓存到期后重新向 Mojang 校验；`false`：**缓存永不过期**，命中后一直使用缓存里的 UUID 和皮肤，不再联网刷新 |
| `cache.ttl.hours` | `24` | 缓存有效期（小时） |
| `cache.staleOnFailure` | `true` | 缓存已过期但刷新失败（连接超时 / 429 限流 / 无网络）时，是否继续使用旧缓存里的真实 UUID + 皮肤；`false` 为旧行为：丢弃条目、同步查询、失败回退离线 UUID |
| `cache.staleRefreshRetryMinutes` | `5` | 后台刷新失败后，间隔多少分钟再试 |

## 缓存

缓存文件为 `config/whoareyou-cache.json`（不随存档走，和其他服务端配置放在一起）：

```jsonc
{ "version": 2, "entries": { "notch": {
    "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5",
    "texturesValue": "eyJ0aW1lc3RhbXAi...",   // 皮肤本体（base64 的 textures 属性）
    "texturesSignature": "...",                // 可选；Mojang 未返回签名时不写入
    "expiresAt": 1790000000000,                // 整条记录的过期时间（到期后重新解析）
    "texturesExpiresAt": 1790000000000,        // 皮肤部分的过期时间
    "nextTexturesRetryAt": 0,                  // 皮肤拉取失败后的下次重试时间
    "nextRefreshAt": 0 } } }                   // 过期条目的下次刷新时间（刷新失败后用作冷却）
```

- 命中缓存有效期为 `cache.ttl.hours`（默认 24 小时，UUID + 皮肤一起复核）；非正版名负缓存 1 小时，不受 `cache.expiration.enabled` 影响。
- **过期后默认行为（`cache.staleOnFailure=true`）**：距上次登录再久，只要条目还在，登录**立即**使用旧缓存里的真实 UUID + 上次的皮肤，不等待网络；同时后台单线程尝试刷新，成功则写回新数据，失败则继续用旧缓存，并等 `cache.staleRefreshRetryMinutes`（默认 5 分钟）后才再试。所以即便 Mojang 一直超时，玩家也不会掉回离线 UUID，登录也不会被拖慢。
- 把 `cache.staleOnFailure` 设为 `false`：过期条目会被直接丢弃并同步重新查询，失败则回退离线 UUID（旧版行为，登录可能要等 3 秒 + 4 秒的超时 ×2）。
- 把 `cache.expiration.enabled` 设为 `false`：缓存永不过期，命中后不再发起任何刷新请求。
- 如果 UUID 查询成功但皮肤拉取失败：记录保留 UUID（已有旧皮肤时沿用旧皮肤），5 分钟后只重试皮肤；这期间登录仍能拿到真实 UUID。
- 删除缓存文件即可强制刷新；每次新的查询完成后会原子重写。

## 实现方式

- **Forge 1.18.2 / 1.19.2 / 1.20.1** —— 用 mixin `@Inject` 挂在 `ServerLoginPacketListenerImpl#createFakeProfile(GameProfile)` 的 `RETURN`（这是私有的离线档案构造函数，只在 `gameProfile.isComplete() == false` 即离线模式时被调用）。替换返回值为带真实 UUID 和 `textures` 的真实档案。Refmap（`whoareyou.refmap.json`）在正式环境中映射到 SRG `m_10038_`。
- **NeoForge 1.21.1** —— 1.20.2 起登录流程变了：离线档案由 `UUIDUtil.createOfflineProfile(name)` 生成，再传给 `ServerLoginPacketListenerImpl#startClientVerification(GameProfile)`。我们对该方法使用 `@ModifyVariable(argsOnly = true, at = HEAD)`；NeoForge 运行时直接使用 Mojang 名，因此不需要 refmap，`[[mixins]] config` 声明在 `neoforge.mods.toml` 里。

两个注入点对 UUID 版本不是 v3 的档案都是空操作，因此正版登录会话（v4 UUID）永远不会被触碰。

## 安全提示

- 这是 **UUID / 皮肤映射，不是登录认证**。离线模式下任何人都能用任意名字进服，也就任何人都能冒用正版玩家的身份和数据。对外公开的服务器请搭配登录认证 mod 使用（Auth mod、DirectAuth、NEOAuth 等）。
- 查询不区分大小写；正版玩家进服后保留自己输入的名字。
- 只对存在的正版用户名生效；改过名的账号按**当前**名字匹配。

## 从源码构建

每个子目录都是一个独立的 Gradle 工程（Forge 用 ForgeGradle，NeoForge 用 ModDevGradle）。Forge 需要 Java 17，NeoForge 需要 Java 21。代理设置不随仓库提交：如网络需要，请在你自己的 `~/.gradle/gradle.properties` 中加入 `systemProp.http(s).proxyHost/Port`。Wrapper 默认指向腾讯镜像（想用官方源可改 `gradle/wrapper/gradle-wrapper.properties`）。

```bash
cd forge-1.20.1    && ./gradlew build   # 产物在 build/libs
cd neoforge-1.21.1 && ./gradlew build
```

`selftest/SelfTest.java` 是脱离 Minecraft 的解析/缓存冒烟测试（用 `selftest/libs` 里的 gson/slf4j/authlib/guava 加上 `forge-1.20.1/build/classes` 编译）；`selftest/StaleTest.java` 覆盖「缓存过期后旧缓存立即可用、后台刷新」以及 `cache.expiration.enabled=false` 两种情况。

---

# English

**English** | [简体中文](#whoareyou)

> A server-side-only Minecraft mod for 1.18.2 / 1.19.2 / 1.20.1 (Forge) and 1.21.1 (NeoForge):  
> on offline-mode servers, it restores the real Mojang UUID **and** real skin for premium usernames, with a local cache.

Ported from [WhoAmI](https://modrinth.com/mod/who-am-i) by Calyren (CalinXD) — original repo  
[Calyren/offline-uuids-1.20.1](https://github.com/Calyren/offline-uuids-1.20.1) (CC0-1.0).

Our fork is published as **WhoAreYou** (mod id `whoareyou`, package `dev.cxd.whoareyou`) so it does not  
collide with the original mod id `whoami` — you can drop it in as a replacement for WhoAmI.

## Why this mod

The idea came from the "custom LAN" mod, which offers **offline login + UUID fixing**. That pattern  
solves two real headaches: premium (online) login often fails to reach the Mojang authentication  
servers, and once you switch to offline mode you then need an extra skin patch just to see premium  
skins. But on the server side such solutions are mostly **plugins**, and the few **mods** that can do it  
require every **client** to install them too, which is awkward for a dedicated server.

AI helped us find [WhoAmI](https://modrinth.com/mod/who-am-i), a **pure server-side** mod — but it  
**cannot fetch skin data**, has **no caching**, and only supports **1.21 on NeoForge and Fabric**. So  
we used AI to build this improved version and add Forge ports for 1.18 through 1.20.1.

## Compared with the original WhoAmI

The original mod only swaps the offline (v3) UUID for the real Mojang UUID via `api.mojang.com`,  
with a 5 s timeout and no caching. This port keeps that behaviour and adds:

- **Skin injection** — also fetches the `textures` property from `sessionserver.mojang.com`  
  and puts it on the profile, so premium names show their real skin on an offline server.
- **Cache (UUID + skin together)** — persisted to `config/whoareyou-cache.json`; a cached login  
  needs zero network requests. Skin has its own retry logic (a failed skin download is retried  
  after 5 min without redoing the UUID lookup).
- Better lookup endpoint (`api.minecraftservices.com`, legacy `api.mojang.com` as fallback),  
  short connect/read timeouts (3 s / 4 s), back-off on failures, negative caching of  
  non-premium names for 1 h, and a clean fall-back to the offline UUID on any error.
- **Configurable expiration** — `config/whoareyou.properties` can switch cache expiration off
  entirely (cache forever, no network), tune the TTL, and choose whether a failed refresh keeps
  serving the stale cached profile (on by default — **network timeouts never block a login**).

## Builds

Grab the jars from this repository's [Releases](../../releases) page:

| File                                  | MC     | Loader          | Java |
| ------------------------------------- | ------ | --------------- | ---- |
| `whoareyou-forge-1.18.2-1.2.0.jar`    | 1.18.2 | Forge 40.x      | 17   |
| `whoareyou-forge-1.19.2-1.2.0.jar`    | 1.19.2 | Forge 43.x      | 17   |
| `whoareyou-forge-1.20.1-1.2.0.jar`    | 1.20.1 | Forge 47.x      | 17   |
| `whoareyou-neoforge-1.21.1-1.2.0.jar` | 1.21.1 | NeoForge 21.1.x | 21   |

Server-side only. Players do not install anything.

## Install

1. Put the jar for your MC version into the server's `mods/` folder.
2. Make sure the server runs offline: `online-mode=false` in `server.properties`.
3. Restart. On first join for a premium name the server logs:  
   `[WhoAreYou] Resolved real UUID for 'Name': <uuid> (skin cached)`  
   Non-premium names keep their normal offline UUID.

If you still have the original WhoAmI jar, remove it first — both mods rewrite the login  
profile and would both query Mojang.

## Configuration

On first start `config/whoareyou.properties` is generated (restart the server after editing):

| Option | Default | Meaning |
|---|---|---|
| `cache.expiration.enabled` | `true` | `true`: re-check against Mojang after the TTL; `false`: **cache never expires** — cached UUID + skin are always served, no network |
| `cache.ttl.hours` | `24` | cache lifetime in hours |
| `cache.staleOnFailure` | `true` | when refreshing an expired entry fails (timeout / 429 / offline), keep serving the stale cached UUID + skin; `false` = old behaviour (drop it, synchronous lookup, offline UUID on failure) |
| `cache.staleRefreshRetryMinutes` | `5` | delay before retrying a failed background refresh |

## Cache

`config/whoareyou-cache.json` (world-independent, next to other server configs):

```jsonc
{ "version": 2, "entries": { "notch": {
    "uuid": "069a79f4-44e9-4726-a5be-fca90e38aaf5",
    "texturesValue": "eyJ0aW1lc3RhbXAi...",   // the skin itself (base64 textures payload)
    "texturesSignature": "...",                // optional; absent if Mojang sends none
    "expiresAt": 1790000000000,                // when the whole entry is due for re-resolution
    "texturesExpiresAt": 1790000000000,        // skin part expiry
    "nextTexturesRetryAt": 0,                  // retry time after a failed skin fetch
    "nextRefreshAt": 0 } } }                   // cooldown for refreshing an expired entry
```

- Hit TTL is `cache.ttl.hours` (default 24 h, UUID + skin re-checked together); negative TTL is
  1 h and ignores `cache.expiration.enabled`.
- **Default behaviour for expired entries (`cache.staleOnFailure=true`)**: however old the entry
  is, the login **immediately** gets the real UUID + last known skin; a single background worker
  then tries to refresh it. On success the cache is updated; on failure the stale entry stays in
  use and the retry is delayed by `cache.staleRefreshRetryMinutes` (default 5). Repeated timeouts
  never slow the login down or drop the player back to the offline UUID.
- `cache.staleOnFailure=false`: expired entries are dropped and looked up synchronously, falling
  back to the offline UUID on failure (old behaviour; a login may wait 3 s + 4 s timeout twice).
- `cache.expiration.enabled=false`: the cache never expires and no refresh is ever attempted.
- If the UUID lookup succeeded but the skin fetch failed, the UUID is kept (a previously cached
  skin is carried over if available) and only the skin is retried after 5 min; logins in between
  still get the real UUID.
- Delete the file to force a refresh; it is rewritten atomically after each new lookup.

## How it hooks the game

- **Forge 1.18.2 / 1.19.2 / 1.20.1** — mixin `@Inject` at `RETURN` of  
  `ServerLoginPacketListenerImpl#createFakeProfile(GameProfile)` (the private offline-profile  
  builder, only called when `gameProfile.isComplete() == false`, i.e. offline mode). Replaced  
  return value = real profile with real UUID + `textures`. Refmap (`whoareyou.refmap.json`) maps  
  it to SRG `m_10038_` for production.
- **NeoForge 1.21.1** — the login flow changed in 1.20.2+: offline profile is  
  `UUIDUtil.createOfflineProfile(name)` and is passed to  
  `ServerLoginPacketListenerImpl#startClientVerification(GameProfile)`. We use  
  `@ModifyVariable(argsOnly = true, at = HEAD)` on that method; NeoForge runs on Mojang names  
  at runtime, so no refmap is needed. `[[mixins]] config` is declared in `neoforge.mods.toml`.

Both hooks are no-ops for profiles whose UUID is not version 3, so online-mode sessions  
(v4 UUIDs) are never touched.

## Safety notes

- This is a **UUID/skin mapper, not authentication**. On an offline-mode server anyone can  
  join with any name, so anyone can claim a premium player's identity and data. Pair it with  
  a login/auth mod (Auth mod, DirectAuth, NEOAuth, etc.) if the server is public.
- Names are case-insensitive for lookup; a premium player keeps the name they typed.
- Works only for premium usernames that exist; renamed accounts are matched by their  
  *current* name.


## Build from source

Each folder is a standalone Gradle project (ForgeGradle for Forge, ModDevGradle for  
NeoForge). Java 17 for Forge, Java 21 for NeoForge. Proxy settings are not committed: if  
your network needs one, add `systemProp.http(s).proxyHost/Port` to your own  
`~/.gradle/gradle.properties`. Wrapper distributions point to the Tencent mirror (edit  
`gradle/wrapper/gradle-wrapper.properties` if you prefer `services.gradle.org`).

```
cd forge-1.20.1    && ./gradlew build   # jar in build/libs
cd neoforge-1.21.1 && ./gradlew build
```

`selftest/SelfTest.java` is a Minecraft-free smoke test for the resolver/cache (compile  
against the gson/slf4j/authlib/guava jars in `selftest/libs` + `forge-1.20.1/build/classes`).
`selftest/StaleTest.java` covers expired-cache serving (immediate stale + background refresh)
and `cache.expiration.enabled=false`.
