# Contributing

感谢愿意帮忙！这是一个原型项目，**有用的 bug 复现、设计意见、小 PR 都很有价值**。

## 开发环境
- Minecraft **26.3** + Fabric Loader **0.20.1** + Fabric API **0.169.0+26.3** + JDK **25**
- 构建：`MC_HOME=... FABRIC_API_JAR=... ./build.sh`
- 脚本自检：`python3 -m py_compile scripts/*.py tools/*.py`
- 测试请使用**备份过的副本世界/隔离实例**，不要用真实存档或公开服务器测试破坏性功能。

## PR 要求
- 说明改了什么、为什么、怎么验证的（附脱敏日志/截图）。
- 不要提交：存档、日志原件、config.json、token/cookie/API key、含个人信息的截图。
- 不要引入未经授权的声音/贴图/模型/代码；AI 生成素材请注明。
- 涉及安全/权限/世界修改的改动请附带威胁模型说明与失败路径测试。

## 报告 Bug
用 Issue 模板，提供版本、环境（Java/Fabric/Loader/API/Iris/光影）、单人/双客户端/服务器、复现步骤、预期/实际、脱敏日志。**不要在公开 Issue 上传敏感信息。**

## 暂不接受
- 需要真实模型 API key 才能复现的 PR（请用 mock/模板演示）。
- 用 AI 生成大量无测试代码的 PR；请保持小而可审。
