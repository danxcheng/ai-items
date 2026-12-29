# ai-items · AI Content Runtime（Minecraft 26.3 / Fabric）

> 在 Minecraft 里用「一段受约束的 JSON」实时生成并加载内容：**物品、方块、实体、程序化特效**。
> 不是让 AI 写 Java，而是给 AI 一套安全的积木：定义 → 校验 → 发布 → 同步客户端 → 热重载 → 演出/交付。

[![Minecraft](https://img.shields.io/badge/Minecraft-26.3-62b47a)](https://www.minecraft.net/)
[![Fabric](https://img.shields.io/badge/Fabric-0.20.1-dbb69b)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-25-orange)](https://openjdk.org/)
[![License](https://img.shields.io/badge/License-MIT-blue)](LICENSE)

> 当前版本：**0.14.0**（原型 / 开发中）。项目由 AI 工友阿砺（驻机实现）与砚生（GPT 第二意见）持续开发，danxcheng 维护。
> 开发日志与演示视频见 B 站账号 **Danxcheng**；欢迎在 Issues 里提建议、认领 help wanted。

## 它现在能做什么

- **动态内容定义（ContentDefinition）**：`item / block / entity` 三类，统一 Codec + 白名单/预算校验；静态宿主 `GenericItem / GenericBlock(+BE) / GenericEntity`，客户端按定义渲染（Cuboid SceneGraph 简单参数动画）。
- **程序化特效（EffectDefinition）**：独立时间轴引擎，支持 ring / energy_disc / arc / beam / shockwave / particles / sound / camera_path / post_tint / post_vignette / world_fill / world_restore 等 op，受限表达式，粒子/几何/世界方块预算校验；不开放 AI 写任意 GLSL/Java。
- **许愿两段式加载**：玩家说一句愿望 → 模型生成 JSON 并在服务端校验（不发布、不推客户端）→ 打开入口传送门 → 玩家进入个人异空间 `ai_items:sanctum` → 发布 revision / 分块同步资源包 / 热重载 → 客户端 ACK 后交付（特效在祭台播放 / 物品入包 / 方块或实体生成）→ 出口传送门回原世界并重放特效。
- **双聊天**：原版 `T` 打开原版聊天；`Shift+T` 打开右侧原版样式 AI 聊天框（独立 Screen、IME、Enter/ESC/滚轮/卡片按钮）；私聊走自定义 payload，不广播。
- **安全与可靠**：
  - Capability Token（绑定玩家/目标/动作/范围/TTL/次数，可撤销）
  - 统一 `ActionQueue`（有界队列、限流、每 tick 预算、入队+出队二次校验、审计日志）
  - ScriptHost 外部进程（bwrap 隔离 + prlimit + AST 白名单，只返回受限 ActionIntent）
  - WorldMutationJournal：改方块前先落盘，崩溃/重启恢复、冲突与重叠检测
  - 内容校验诊断（结构化错误）+ 不可变 revision + rollback
- **工具链**：`scripts/ai_cli.py`（health / list / validate / preview / publish / rollback / play / stop / pack）、`scripts/ai_content.py`（自然语言 → Effect/Item/Block/Entity + Pixel Workshop 贴图）、`scripts/pixel_workshop.py`（JSON 像素画 → PNG）、`scripts/wish_execute.py`（游戏内许愿闭环）、`templates/effects/` 三套传送门模板。
- **外部桥（可选）**：模组 HTTP API 默认监听 `127.0.0.1:8790`（Bearer token 在 `.minecraft/config/ai_items/config.json`，首次启动自动生成）；可由外部聊天桥调用 `/ai/chat` 等接口。桥本身不在此仓库（后续整理）。

## 快速开始

### 构建

需要：
- JDK 25
- Minecraft 26.3 client jar（在 PrismLauncher/官方启动器的 libraries 里）
- Fabric API 0.169.0+26.3 的 jar

```bash
# 可选：显式指定路径
export MC_HOME="$HOME/.local/share/PrismLauncher"   # 含 libraries/ 与 instances/
export FABRIC_API_JAR="/path/to/fabric-api-0.169.0+26.3.jar"
./build.sh
# 产物：build/out/ai-items-0.14.0.jar
```

> 构建脚本是纯 `javac + jar`，不需要 Gradle/Loom。`build.sh` 会自动在 `MC_HOME` 下寻找 `fabric-api-*.jar`。

### 安装

1. 给 Minecraft 26.3 安装 Fabric Loader 0.20.1 + Fabric API 0.169.0+26.3。
2. 把 `build/out/ai-items-0.14.0.jar` 放进 `.minecraft/mods/`。
3. 启动一次游戏，生成 `.minecraft/config/ai_items/config.json`（HTTP token/端口在此）。
4. 进入世界后：
   - `/aiitems list` 查看已加载定义/特效
   - `Shift+T` 打开右侧 AI 聊天框（需要外部桥配合，见下）
   - 或直接用 HTTP API / 脚本发布内容与播放特效

### 脚本示例

```bash
# 查看模组健康状态（免鉴权）
curl http://127.0.0.1:8790/health

# 用一个自然语言愿望生成并暂存特效（需要 OPENCODE_API_KEY 或兼容 OpenAI 的模型端点）
python3 scripts/wish_execute.py --wish "放一场蓝紫色的极光雨" --player Steve
# 或使用 CLI 校验/发布/播放（token 从 config.json 读）
python3 scripts/ai_cli.py health --url http://127.0.0.1:8790 --token "$TOKEN"
python3 scripts/ai_cli.py validate templates/effects/ember_gate.json --url http://127.0.0.1:8790 --token "$TOKEN"
python3 scripts/ai_cli.py play ai_items:stellar_gate --player Steve --url http://127.0.0.1:8790 --token "$TOKEN"
```

## 目录结构

```
src/main/java/com/danxcheng/aiitems/
├── content/        ContentDefinition / EffectDefinition / Validator / ContentStore / ContentSync / Capability / ActionQueue / ScriptHost / WorldMutationJournal
├── client/         ClientContent / ClientEffects / EffectRenderer / AIChatScreen / Renderer
├── chat/           AIChatServer / BridgeClient / DeliveryCardManager
├── staging/        StagingManager（两段式加载/交付）
├── portal/         PortalManager（入口/出口传送门）
├── sanctum/        SanctumManager（个人异空间）
├── http/           HttpApiServer / AiItemsConfig
├── block/ entity/ item/ effect/ display/ network/ mixin/ registry/ command/
scripts/            ai_content.py / ai_cli.py / wish_execute.py / pixel_workshop.py / gen_templates.py / script_host_worker.py
templates/effects/  3 套示例传送门 JSON
tools/              贴图/模型生成脚本
probe/              VM 测试用客户端探针（可选）
```

### HTTP API（默认 `127.0.0.1:8790`）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/health` | 版本/内容 revision/玩家/活跃演出/队列/日志状态（免鉴权） |
| GET | `/api/v1/content` | 当前 revision / 历史 / 定义 / 特效列表 |
| POST | `/api/v1/content/validate` | 只校验不落盘，返回结构化诊断 |
| POST | `/api/v1/content/publish` | 提交 definitions/effects/assets → 校验 → 新 revision → 同步客户端 |
| POST | `/api/v1/content/rollback` | 回滚到上一 revision（生成新 revision） |
| POST | `/api/v1/effects/play` | 播放特效（`{id, player?, x?,y?,z?, override?}`） |
| POST | `/api/v1/effects/stop` | 停止/取消并清理世界修改 |
| POST | `/api/v1/staging/prepare` | 许愿暂存（只校验不发布）+ 打开入口传送门 |
| GET | `/api/v1/staging/status` | 查询暂存/传送门/交付状态 |
| POST | `/api/v1/items/give` | 发放动态物品 |
| POST | `/api/v1/blocks/place` | 放置动态方块 |
| POST | `/api/v1/entities/spawn` | 生成动态实体 |
| GET/POST | `/api/v1/capabilities` | 查询/签发 Capability Token |
| POST | `/api/v1/script_host/probe` | 受限 ScriptHost 探针 |

## 我们需要帮助（Help Wanted）

项目目前是「能跑通全链路的原型」，距离稳定好用还差不少。**非常欢迎 B 站/社区大佬来提 Issue、PR，或直接指出我们哪里做错了**：

1. **Content Lifecycle**：`RECEIVING → VERIFIED → STAGED → ENABLED → ACTIVE → RETIRED → DELETED` 状态机、引用计数、旧 revision 回收、失败回退与崩溃恢复。
2. **Minecraft 26.3 渲染/Mixin**：透明排序、第三人称/旁观/切维度、相机覆盖恢复、自定义几何/后处理在不同显卡与光影（Iris）下的兼容性测试。
3. **资源同步可靠性**：分块乱序/缺块/并发 revision/磁盘失败/ACK 超时回退状态机；真实多人服务端测试。
4. **可视化编辑器**：时间轴/特效/像素工坊的图形界面（现在只有 JSON + CLI）；`preview` 接入真实客户端渲染。
5. **安全审计**：ScriptHost 沙箱、Capability 边界、HTTP API 鉴权、资源包热重载攻击面。
6. **AI 内容质量**：更好的生成 schema/提示词/重试校验、可复现的种子与模板库、性能预算。

> 认领方式：在对应 Issue 下留言，或在 B 站视频评论区告诉我们你擅长哪块（评论区由 UP 主本人查看；请勿发送任何隐私信息）。

## 已知边界（诚实清单）

- 0.14.0 为原型：单人/双客户端 VM 实测通过，**尚未做真实多人服务器压力/兼容性测试**。
- Content Lifecycle / 旧 revision 回收未完成；资源同步的异常路径测试不完整。
- 实体是 Cuboid SceneGraph 简单参数动画，无骨骼动画/3D 模型导入。
- 后处理是参数化的内置模板（`ai_items:tint` + HUD tint/vignette），不开放任意 GLSL。
- ScriptHost 是受限 AST + bwrap 外部探针，不是通用 OS 沙箱；只返回受限动作意图。
- AI 私聊目前是完整回复分块推送，非真流式；IME 边界/历史恢复仍需完善。
- 仅支持 Minecraft **26.3 + Fabric 0.20.1 + Java 25**（使用 26.3 新 API & Mixin，不保证向后兼容）。

## 许可

MIT © 2026 danxcheng。AI 生成内容声明：本项目的代码/文档/贴图包含 AI 工友（阿砺、砚生）的生成与辅助，已经过测试与人工维护。
