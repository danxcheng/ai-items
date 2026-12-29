# ai-items · AI Content Runtime（Minecraft 26.3 / Fabric）

> ⚠️ **原型警告（请先读）**
> - 当前 **0.14.0 是开发原型，不是经过安全审计的稳定模组**；只建议在**备份过存档的测试世界/隔离环境**使用，不要直接放进公开服务器或珍贵存档。
> - 已测试范围：单人客户端 + 少量双客户端 VM 测试；真实多人服务器、不同显卡/驱动/光影、同步异常路径**未系统测试**。
> - 不开放 AI 写 Java/GLSL；AI 生成的是**受约束 JSON**（白名单 + 预算 + 校验）。`ScriptHost` 是受限 AST 外部探针（bwrap 隔离），**不是通用安全沙箱**。
> - 本项目与 Mojang / Microsoft / Fabric 官方无关，不含任何游戏本体素材；需要自备 Minecraft 26.3 + Fabric。

> 在 Minecraft 里用一段**受约束的 JSON** 实时生成并加载内容：**物品、方块、实体、程序化特效**。
> 不是让 AI 写 Java，而是给 AI 一套安全积木：定义 → 校验 → 发布 → 同步客户端 → 热重载 → 演出/交付。

[![Minecraft](https://img.shields.io/badge/Minecraft-26.3-62b47a)](https://www.minecraft.net/)
[![Fabric](https://img.shields.io/badge/Fabric-0.20.1-dbb69b)](https://fabricmc.net/)
[![Java](https://img.shields.io/badge/Java-25-orange)](https://openjdk.org/)
[![License](https://img.shields.io/badge/License-MIT-blue)](LICENSE)

> 当前版本：**0.14.0**（原型 / 开发中）。由 AI 工友阿砺（驻机实现）与砚生（GPT 第二意见）持续开发，danxcheng 维护。
> 开发日志与演示视频见 B 站账号 **Danxcheng**；欢迎在 [Issues](https://github.com/danxcheng/ai-items/issues) 里提建议、认领 help wanted。

## 它现在能做什么（诚实状态表）

| 功能 | 状态 | 说明 |
|---|---|---|
| ContentDefinition（item/block/entity） | ✅ 已实测（单人/双客户端 VM） | 统一 Codec + 白名单/预算校验；GenericItem / GenericBlock(+BE) / GenericEntity 静态宿主 |
| EffectDefinition 时间轴引擎 | ✅ 已实测（单人/双客户端 VM） | ring/energy_disc/arc/beam/shockwave/particles/sound/camera_path/post_tint/post_vignette/world_fill/world_restore；受限表达式 + 预算校验 |
| 许愿两段式加载（实验入口） | ✅ 已实测（单人；需外部桥+模型） | 愿望→模型生成 JSON→服务端校验暂存→入口传送门→个人异空间→发布/同步/ACK→交付→回原世界重放。**「许愿」是实验入口，不是稳定玩法承诺** |
| 双聊天 + 右侧原版样式聊天框 | ✅ 已实测（VM 按键/IME/私聊隔离） | `T` 原版聊天；`Shift+T` 右侧 AI 聊天（独立 Screen/payload，不广播） |
| Capability + ActionQueue | ✅ 基础闭环已测 | 令牌绑定玩家/目标/动作/范围/TTL/次数；有界队列/限流/二次校验/审计日志；**非完整安全审计** |
| ScriptHost | ⚠️ 受限原型 | bwrap+prlimit+AST 白名单外部探针，只返回受限 ActionIntent；**不是通用 OS 沙箱** |
| WorldMutationJournal | ✅ 基础恢复/冲突/崩溃已测 | 改方块前落盘；重启恢复、冲突/重叠跳过；备份/持久化边界待加强 |
| 资源包分块同步 / 热重载 | ⚠️ 原型（正常路径已测） | 乱序/缺块/并发 revision/磁盘失败/ACK 超时回退**未系统测试** |
| 校验诊断 + 不可变 revision + rollback | ✅ 已实测 | 结构化错误（8 类）；失败不改 revision；rollback 生成新 revision |
| Content Lifecycle / 旧 revision 回收 | ❌ 计划中 | 状态机、引用计数、失败/崩溃回退回收未完成 |
| 可视化编辑器 / 真实客户端 preview | ❌ 计划中 | 目前只有 JSON + CLI；`preview` 仅结构校验 |
| 真实多人服务器 / 多显卡 / 光影兼容 | ❌ 未系统测试 | 只做过单人与双客户端 VM（Xvfb+llvmpipe）测试 |

## 快速开始

### 构建

需要：
- JDK 25
- Minecraft 26.3 client jar（PrismLauncher/官方启动器 libraries 中）
- Fabric API 0.169.0+26.3 的 jar（放在任意实例 mods 里或显式指定）

```bash
# 可选：显式指定路径（下面只是示例，按你的实际安装位置改）
export MC_HOME="$HOME/.local/share/PrismLauncher"   # 含 libraries/ 与 instances/
export FABRIC_API_JAR="/path/to/fabric-api-0.169.0+26.3.jar"
./build.sh
# 产物：build/out/ai-items-0.14.0.jar
```

> 纯 `javac + jar`，不需要 Gradle/Loom。`build.sh` 会在 `MC_HOME` 下寻找 `fabric-api-*.jar`。
> 支持版本矩阵：Minecraft **26.3** / Fabric Loader **0.20.1** / Fabric API **0.169.0+26.3** / Java **25**。其他版本不保证。

### 安装

1. 在**测试用** Minecraft 26.3 实例安装 Fabric Loader 0.20.1 + Fabric API 0.169.0+26.3，并备份存档。
2. 把 `build/out/ai-items-0.14.0.jar` 放进 `.minecraft/mods/`。
3. 启动一次游戏，生成 `.minecraft/config/ai_items/config.json`（HTTP token/端口在此，**不要提交/分享**）。
4. 进入世界：
   - `/aiitems list` 查看已加载定义/特效
   - `Shift+T` 打开右侧 AI 聊天框（需要外部桥，桥不在本仓库）
   - 或直接用 HTTP API / 脚本发布内容与播放特效

### 无需模型的最小演示

```bash
# 查看模组健康状态（免鉴权；会暴露版本/玩家数量等运行信息，别把 8790 暴露到公网）
curl http://127.0.0.1:8790/health

# 用模板校验/播放一个内置传送门特效（token 从 config.json 读）
TOKEN=$(python3 -c "import json;print(json.load(open('.minecraft/config/ai_items/config.json'))['http_token'])")
python3 scripts/ai_cli.py validate templates/effects/ember_gate.json --url http://127.0.0.1:8790 --token "$TOKEN"
python3 scripts/ai_cli.py play ai_items:stellar_gate --player Steve --url http://127.0.0.1:8790 --token "$TOKEN"
```

### 实验性的「许愿」脚本（需要自备模型凭据）

```bash
# 需要 OPENCODE_API_KEY（或改 scripts/ai_content.py 接入兼容 OpenAI 的模型端点）；仓库不附带任何密钥
export OPENCODE_API_KEY="你的 key"   # 建议放环境变量/密钥管理，不要写进脚本或 shell 历史
python3 scripts/wish_execute.py --wish "放一场蓝紫色的极光雨" --player Steve
```

> `wish_execute.py` 会调用外部模型生成 JSON，再由模组校验；请不要在公开服务器/未备份存档中试。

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
probe/              VM 测试用客户端探针（可选，不随构建产物提交）
```

### HTTP API（默认只监听 `127.0.0.1:8790`）

> 除 `/health` 外都需要 `Authorization: Bearer <config.json 的 http_token>`。仓库不附带 token，首次启动生成。带副作用端点会修改世界/客户端状态，别暴露到公网。

| 方法 | 路径 | 鉴权 | 副作用 | 说明 |
|---|---|---|---|---|
| GET | `/health` | 否 | 只读 | 版本/内容 revision/玩家数量/活跃演出/队列/日志状态 |
| GET | `/api/v1/content` | 是 | 只读 | 当前 revision / 历史 / 定义 / 特效列表 |
| POST | `/api/v1/content/validate` | 是 | 只读 | 只校验不落盘，返回结构化诊断 |
| POST | `/api/v1/content/publish` | 是 | 写内容+同步客户端 | 校验 → 新 revision → 分块同步/热重载 |
| POST | `/api/v1/content/rollback` | 是 | 写内容+同步 | 回滚到上一 revision（生成新 revision） |
| POST | `/api/v1/effects/play` | 是 | 播特效/可能改世界 | 播放特效；`WORLD_MODIFY` 会按 Journal 恢复 |
| POST | `/api/v1/effects/stop` | 是 | 清理演出/恢复世界 | 停止/取消 |
| POST | `/api/v1/staging/prepare` | 是 | 暂存+开传送门 | 许愿两段式：只校验不发布 + 开入口门 |
| GET | `/api/v1/staging/status` | 是 | 只读 | 暂存/传送门/交付状态 |
| POST | `/api/v1/items/give` | 是 | 改玩家背包 | 发放动态物品 |
| POST | `/api/v1/blocks/place` | 是 | 改世界 | 放置动态方块 |
| POST | `/api/v1/entities/spawn` | 是 | 生成实体 | 生成动态实体 |
| GET/POST | `/api/v1/capabilities` | 是 | 写授权 | 查询/签发 Capability Token |
| POST | `/api/v1/script_host/probe` | 是 | 受限额执行 | 受限 ScriptHost 探针（只读输入+受限动作） |

## 我们需要帮助（Help Wanted）

项目是「能跑通全链路的原型」，欢迎在对应 Issue 下留言或提 PR（不需要无偿接手大活，指出设计问题/给最小复现也很有帮助）：

1. **Content Lifecycle**：[Issue #1](https://github.com/danxcheng/ai-items/issues/1) — 状态机、引用计数、旧 revision 回收、失败/崩溃恢复。
2. **Minecraft 26.3 渲染/Mixin/光影兼容**：[Issue #2](https://github.com/danxcheng/ai-items/issues/2) — 透明排序、相机恢复、第三人称/切维度、Iris 兼容测试。
3. **可视化编辑器/像素工坊/真实预览**：[Issue #3](https://github.com/danxcheng/ai-items/issues/3)
4. **安全审计（威胁模型审阅）**：[Issue #4](https://github.com/danxcheng/ai-items/issues/4) — ScriptHost/Capability/HTTP API/资源同步；请**不要**在公开 Issue 上传 token/存档/含隐私日志。
5. 更多小 Issue 见 Issues 列表（有验收标准/复现步骤/相关目录）。

提交报告请用 Issue 模板，提供：版本、Fabric Loader/API、Java、Iris/光影、单人/双客户端/服务器、复现步骤、预期/实际、**脱敏后的**日志。**不要上传存档、账号 Cookie、模型密钥或含个人信息的截图。**

## 已知边界（诚实清单）

- 0.14.0 为原型：单人/双客户端 VM 实测通过，**尚未做真实多人服务器压力/兼容性测试**。
- Content Lifecycle / 旧 revision 回收未完成；资源同步异常路径测试不完整。
- 实体是 Cuboid SceneGraph 简单参数动画，无骨骼动画/3D 模型导入。
- 后处理是参数化内置模板（`ai_items:tint` + HUD tint/vignette），不开放任意 GLSL。
- ScriptHost 是受限 AST + bwrap 外部探针，不是通用 OS 沙箱；只返回受限动作意图。
- AI 私聊目前完整回复分块推送，非真流式；IME 边界/历史恢复仍需完善。
- 仅支持 Minecraft **26.3 + Fabric 0.20.1 + Java 25**，不保证向后兼容。
- 素材/声音：本仓库生成脚本输出的贴图/JSON 为项目自制；不包含任何 Mojang 素材或第三方音效/音乐。若贡献素材请确保你有权以 MIT 兼容方式提交并注明署名。

## 参与与安全

- 贡献指南：[CONTRIBUTING.md](CONTRIBUTING.md)
- 安全问题请走 [SECURITY.md](SECURITY.md) 的私密渠道，不要公开贴 token/漏洞细节。
- 行为准则：[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md)

## 许可

MIT © 2026 danxcheng。AI 生成内容声明：本项目的代码/文档/贴图包含 AI 工友（阿砺、砚生）的生成与辅助，已经过测试与人工维护。
