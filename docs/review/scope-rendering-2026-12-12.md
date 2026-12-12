# 瞄准镜渲染审查与修复（2026-12-12）

基准：本地 `tmp/TACZ-1.20.1`，对照当前 master 工作区。审查范围包括附件模型的模板状态机、第一人称投影、镜片延迟绘制、准星重放、镜口轮廓、热成像、FBO 与断线释放。验收按用户最新要求只运行本地 `gradlew compileJava`，不运行 Spotless，不复制 Gradle home 或 wrapper。

## 已修复

| 问题 | 修复 | 上游依据（路径相对上游 src/main） |
| --- | --- | --- |
| `ScopeLensContour` 原为空实现，镜口精确轮廓始终关闭；GLSL 120 不能实现的注释理由错误 | 补齐模板 mask、RGBA8 字节种子、两张 512² NEAREST 纹理及 JFA+1；使用像素中心 texture2D 等价替代 texelFetch；接回镜片 shader | `java/com/tacz/guns/client/renderer/scope/ScopeLensContour.java:49-143`；`resources/assets/tacz/shaders/core/scope_lens_seed.fsh:10-21`、`scope_lens_distance.fsh:10-34`、`scope_lens.fsh:51-69` |
| 镜片及热掩膜 pass 只恢复混合开关，丢失独立 RGB / alpha 混合因子；RenderType 还把 RGB 因子写回 alpha | 两处均保存、恢复四个因子；镜片状态另保存 dither、alpha test、模板写掩码和当前颜色，确保轮廓字节打包不受固定管线影响 | `java/com/tacz/guns/client/renderer/scope/ScopeLensRenderer.java:444-447,496-497`；alpha test 等是 1.7.10 平台状态 |
| capture 的功能文字可触发字形纹理上传，污染后续枪体纹理绑定 | capture 统一保存和恢复 unit 0 绑定与活动纹理单元 | `java/com/tacz/guns/client/renderer/scope/ScopeLensRenderer.java:99-128` |
| 镜片 sampler 占用 lightmap 单元；延迟准星在手部已关闭 lightmap 后重放，普通及 illuminated 准星无法按原 UV2 区分亮度 | 镜片绘制后立即恢复三个 sampler 绑定；准星按顶点格式重启原版 lightmap，并成对恢复绑定、开关、纹理矩阵 | `java/com/tacz/guns/client/renderer/scope/ScopeLensRenderer.java:196-209` 重放原材质；`java/com/tacz/guns/client/model/bedrock/BedrockPart.java` 的 illuminated / packed light；本地 `build/rfg/minecraft-src/java/net/minecraft/client/renderer/EntityRenderer.java:819-850` |
| 临时 FBO 操作只保存 DRAW，却通过 GL_FRAMEBUFFER 覆盖 READ 和 DRAW | MainFramebufferStencil 查询只改 DRAW；补挂、CaptureStencil 与热成像深度借用后的清理分别恢复 READ / DRAW | `java/com/tacz/guns/client/renderer/scope/ScopeLensRenderer.java:98,123-124` |
| reticle 的 target 设置发生在材质 setup 之前 | 按上游顺序在 setup 后重绑 target、设置模板和关闭深度 | `java/com/tacz/guns/client/renderer/scope/ScopeLensRenderer.java:197-209` |
| 热掩膜在外部颜色写掩码下清屏，旧热源可能残留；清深度依赖外部值 | 清屏前打开全通道与深度写入，并明确 clearDepth=1 | `java/com/tacz/guns/client/renderer/scope/ScopeThermalRenderer.java:138-149` |
| 热掩膜缺少当前目标 / viewport 闸门 | 只接受具有有效场景深度的主目标及完整 viewport；不支持时保持未就绪 | `java/com/tacz/guns/client/renderer/scope/ScopeThermalRenderer.java:125-135` |
| 热掩膜在 core profile 下仍执行固定管线；深度失败后继续画无遮蔽热源 | core profile 明确停用；深度 blit 或借用必须至少一条成功，否则退回光学效果，避免隔墙高亮 | `java/com/tacz/guns/client/renderer/scope/ScopeThermalRenderer.java:128-135,154-184`；固定管线禁用属 1.7.10 平台限制 |
| 1.7.10 两眼世界 pass 共享一次收集初始化 | 每眼 setupCameraTransform 前重新开始收集；保留方法 HEAD 的初始化，使首次 FBO 补挂发生在深度清屏之前 | 本地 `build/rfg/minecraft-src/java/net/minecraft/client/renderer/EntityRenderer.java:1215-1240,1429-1447`；1.20.1 无该 anaglyph 循环 |

轮廓新增的 GL 资源只在渲染线程删除；线程无关的 `ScopeLensRenderer.close()` 继续仅打标记。copyTexture 采样边界改成 CLAMP_TO_EDGE，与上游 target 纹理行为一致。纠正历史注释：附件属于 FBO 对象，READ / DRAW 指向同一对象时共享附件，不能以不同绑定点推导出不同附件。

## 对照后保留的实现与平台差异

- 目镜模板状态机及视空间 INVERT 圆、镜片 surface 已按上游实现；不改成投影包围盒几何。Bounds 仅提供 shader / 轮廓范围。依据上游 `BedrockAttachmentModel.java:271-331`、`ScopeLensRenderer.java:273-284,374-418`。
- 每个镜片 capture 自己的模板副本、最终主画面快照及 capture 矩阵重放保留。第一人称投影 / 相机动画使用现有实现，本轮没有调整持枪或镜位。
- 1.7.10 缺少上游实体 VertexConsumer 注入路径，热掩膜仍使用可见热源包围盒，不能宣称与上游实体贴图剪影等价；本轮只修复深度和状态问题。
- GL < 3、core profile、无法提供 stencil 的环境继续明确降级；轮廓 shader / target 失败时使用上游椭圆回退。没有增加对 Angelica core profile 的完整支持。
- 分眼收集修复不等于全链路立体显示验收，原版 anaglyph 的手部投影及通道合成未实机验证。

## 验证

- IDEA 文件级错误检查：修改文件未报告错误；最终以 compileJava 为验收。
- 未启动游戏；内嵌 GLSL 在游戏启动时编译，因此 compileJava 不验证驱动编译和实际画面。
- 主 Agent 经授权执行 `./gradlew.bat --offline compileJava`：**BUILD SUCCESSFUL in 1m 25s**，9 个任务中 3 个执行、6 个已是最新。只使用本机缓存，未运行 Spotless；未复制 Gradle home 或 wrapper。
- 补齐热成像深度借用后的 READ / DRAW 恢复后，再次获授权执行相同命令：**BUILD SUCCESSFUL in 2m 8s**，9 个任务中 1 个执行、8 个已是最新；此结果覆盖最终 Java 代码。
- 最终 `git diff --check` 通过。
