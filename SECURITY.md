# Security Policy

这是一个**开发原型**，尚未经过完整安全审计，不保证适合公开服务器或生产环境。

## 报告安全问题
请**不要**在公开 Issue 里贴可利用细节、账号 Cookie、token、API key 或含隐私的日志。
请通过 GitHub 私有漏洞报告（Security → Report a vulnerability）或联系维护者 danxcheng 私下沟通，并尽量提供：
- 受影响的版本/commit
- 威胁模型（攻击者是谁、能做什么）
- 最小复现步骤（脱敏）
- 影响评估

## 范围
- HTTP API 鉴权/限流/副作用
- Capability Token 边界与撤销
- ScriptHost / ActionQueue / WorldMutationJournal
- 资源包同步/热重载
- 命令/聊天输入与提示词注入（客户端侧仅作参考）
