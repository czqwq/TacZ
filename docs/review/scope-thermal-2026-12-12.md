# 热成像渲染审查（2026-12-12）

对照基准：`tmp/TACZ-1.20.1/src/main/java/com/tacz/guns/client/renderer/scope/ScopeThermalRenderer.java`、对应 `EntityRenderDispatcherMixin.java`、`ScopeVisionMode.java` 与热掩膜 shader。只修改 `ScopeThermalRenderer.java`；本任务不运行 Gradle。

## 确认并修复

1. **遮罩清屏继承颜色写掩码。** 原实现清屏后才打开全部颜色通道，旧帧的热源红通道可能清不掉。上游 `ScopeThermalRenderer.java:138-149` 在清屏前设置全部颜色通道；1.7.10 原版 `build/rfg/minecraft-src/java/net/minecraft/client/renderer/EntityRenderer.java:1381-1389,1429-1430` 的 anaglyph 两眼 pass 也会把分眼颜色掩码直接带到 `RenderWorldLastEvent`。现改为清屏前设置全部颜色写入、深度写入和深度清屏值 1；共享 `RenderState` 负责恢复。
2. **丢失上游场景目标和 viewport 闸门。** 上游 `:125-127` 拒绝默认窗口目标和非完整 viewport，原移植却无条件按主 framebuffer 尺寸生成 mask。在缩放 viewport 或自定义目标上会错配深度。现检查当前目标非 0 且与 `main.framebufferObject` 相同、viewport 原点和尺寸一致。额外的目标 id 相同检查是本移植通过 `main` 对象拷贝深度所需的约束；上游直接借当前 draw framebuffer 的深度。
3. **core profile 保护只覆盖镜片。** 镜片初始化跳过 GLSL 程序后仍会调用热掩膜初始化；热掩膜原来的 `enabled()` 没有 core 检查，可能执行 core profile 无效的固定管线矩阵和 Tessellator 操作。现初始化和每帧使能检查统一拒绝该模式。平台理由：上游 `:157-184` 使用 RenderSystem/VBO，本移植仍依赖固定管线，不能直接等价运行。
4. **缺场景深度时仍然绘制热源，导致隔墙高亮。** 上游 `:128-135,154-156` 在缺深度或附件不完整时不设置 ready。现缺有效主深度附件时早退；深度 blit 失败后只允许成功借用完整场景深度，失败保持未就绪。日志不再宣称支持无遮蔽热源，并区分 `blit-ok` 和 `borrowed`。

## 复核与保留差异

- 上游 `:108-115` 的存活、隐形、相机实体、热源类型条件在移植的 `beginEntity` 中保留；1.7.10 无 spectator 模式。`hasThermalScope` 的内置配件、替换/叠加变体选择与上游 `:87-105` 一致。
- `beginFrame` 重置 collecting/ready/每帧缓存；`render` 把 collecting 关闭后仍可调用 `enabled`，因此不能把 collecting 放入 `enabled` 的条件。关闭连接只请求在渲染线程释放 GPU 目标、保留程序，线程规则未改。
- 热源包围盒代替精确实体剪影是既有移植差异：1.7.10 原版实体渲染不经过上游 MultiBufferSource 的顶点流。未在本轮另造实体剪影重放机制。对应上游 `:227-242` 的精确几何截取仍是明确差异。
- 分眼帧生命周期需主 Agent 综合审查：1.7.10 两眼循环位于一次 `renderWorld` 内，每眼都触发世界末尾和手部 pass。只在 `renderWorld` HEAD 重置会让第二眼继承第一眼的 collecting/lens 列表；已交主 Agent 处理 mixin 插入点。

## 自检

IDEA `get_file_problems(errorsOnly=true)`：`ScopeThermalRenderer.java` 为 0 error；`git diff --check` 通过。未运行 Gradle、未运行 Spotless、未进行实机测试。统一 `compileJava` 验收由主 Agent 在所有任务完成后申请执行。
