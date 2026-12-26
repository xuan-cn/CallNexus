# 供水 AI 主落地决策

**结论（已确认）：供水热线 AI 主流程落在 CallNexus，不落在调度台仓库 `d:\XM\call`（call-dispatch）。**

## 原因

| 能力 | CallNexus | call-dispatch |
|------|-----------|---------------|
| 可视化 AI 工作流 / 对话步骤分流 | 有 | 无 |
| 工单 + 回访列表 | 有 | 无（仅有满意度台账） |
| 供水一级/二级分类与采集 schema | 有 | 无 |
| 水务/户号对接 | 有 | 无 |
| 话机 FAQ + 转分机 | 有（客服侧） | 有（调度薄层） |

客户 PDF（敏感号 → 咨询/反馈/报修/投诉 → 采字段建单 / 查户号 / 紧急转人工）与 CallNexus 产品面一致；在 call-dispatch 复刻属于重复建设。

## 仓库分工

- **CallNexus / CallNexus-UI**：供水 AI 工作流配置、建单、回访、坐席转人工、供水热线运营。
- **call-dispatch**：调度台、话机薄层 AI、满意度回访/外呼；不承接供水热线主流程。
- **远期单入口（可选）**：接入号路由到 CallNexus AI，调度台只做监控，不在 call 内重做工作流引擎。

## 配套文档

- [water-ai-workflow-skeleton.md](./water-ai-workflow-skeleton.md) — 一级四分 + 紧急转人工骨架
- [water-ai-repair-branch-demo.md](./water-ai-repair-branch-demo.md) — 报修示范支路（采集建单）
