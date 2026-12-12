# 瞄准镜渲染审查任务板（2026-12-12）

基准：工作区 master；上游 tmp/TACZ-1.20.1。仅主 Agent 统一申请并运行本地 gradlew compileJava，不运行 Spotless，不复制 Gradle home / wrapper。

| 任务 | 负责人 | 写作用域 | 依赖 | 状态 |
| --- | --- | --- | --- | --- |
| 镜片、轮廓、FBO 与 shader 对照审查 | lens reviewer | ScopeLensContour.java、ScopeLensProgram.java | 无 | 已完成并结束；含轮廓修复 |
| 热成像与生命周期对照审查 | thermal reviewer | ScopeThermalRenderer.java、热成像审查笔记 | 无 | 已完成并结束；含热成像修复 |
| 附件模型、第一人称矩阵与模板对照审查 | 主 Agent | ScopeLensRenderer.java、MainFramebufferStencil.java、RenderType.java、GameRendererMixin.java、综合报告 | 无 | 已完成修复 |
| 综合复核、修复与验收 | 主 Agent | 本任务板及最终报告 | 三项审查完成；所有 teammate 结束后编译 | 已完成；最终授权离线 compileJava 成功（2m 8s），未运行 Spotless |
