package com.tacz.guns.client.renderer.scope;

import java.nio.ByteBuffer;

import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import com.tacz.guns.GunMod;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

/**
 * 上游 ScopeLensContour.java:49-143 的 ocular mask + RGBA8 JFA+1。
 *
 * <p>
 * 1.7.10 没有 TextureTarget/ShaderInstance，改用 GL30 FBO 和 GLSL 120。
 * 上游 scope_lens_seed.fsh:14、scope_lens_distance.fsh:20 的 texelFetch
 * 改为 NEAREST 纹理的像素中心 texture2D；打包字节、逻辑像素网格、底部原点与距离归一化不变。
 * mask 只读借来的 capture 模板；颜色使用独立纹理，避免改写 capture 的场景快照。
 */
@SideOnly(Side.CLIENT)
final class ScopeLensContour {

    static final int MAX_SIZE = 512;
    private static final Target MASK = new Target();
    private static final Target[] TARGETS = { new Target(), new Target() };
    private static int maskProgram;
    private static int seedProgram;
    private static int distanceProgram;
    private static boolean failed;

    private static final String VERTEX = """
        #version 120
        void main() {
            gl_Position = gl_Vertex;
        }
        """;
    private static final String MASK_FRAGMENT = """
        #version 120
        void main() {
            gl_FragColor = vec4(1.0);
        }
        """;
    private static final String SEED_FRAGMENT = """
        #version 120
        uniform sampler2D Sampler0;
        uniform vec2 SourceSize;
        uniform vec2 MapSize;
        uniform vec4 MaskRect;
        void main() {
            vec2 pixel = floor(gl_FragCoord.xy);
            vec2 source = MaskRect.xy + (pixel + 0.5) / MapSize * MaskRect.zw;
            vec2 sourcePixel = floor(clamp(source, vec2(0.0), SourceSize - 1.0));
            float mask = texture2D(Sampler0, (sourcePixel + 0.5) / SourceSize).r;
            vec2 coordinate = pixel + 1.0;
            vec2 high = floor(coordinate / 256.0);
            vec2 low = mod(coordinate, 256.0);
            gl_FragColor = mask < 0.5 ? vec4(high.x, low.x, high.y, low.y) / 255.0 : vec4(0.0);
        }
        """;
    private static final String DISTANCE_FRAGMENT = """
        #version 120
        uniform sampler2D Sampler0;
        uniform vec2 MapSize;
        uniform vec2 PixelScale;
        uniform int JumpStep;
        void main() {
            vec2 pixel = floor(gl_FragCoord.xy);
            vec4 best = vec4(0.0);
            float bestDistance = 1e30;
            for (int y = -1; y <= 1; y++) {
                for (int x = -1; x <= 1; x++) {
                    vec2 neighbour = pixel + vec2(float(x), float(y)) * float(JumpStep);
                    if (any(lessThan(neighbour, vec2(0.0))) || any(greaterThanEqual(neighbour, MapSize))) continue;
                    vec4 encoded = texture2D(Sampler0, (neighbour + 0.5) / vec2(512.0));
                    vec4 bytes = floor(encoded * 255.0 + 0.5);
                    vec2 seed = vec2(bytes.r * 256.0 + bytes.g, bytes.b * 256.0 + bytes.a) - 1.0;
                    if (seed.x < 0.0) continue;
                    vec2 delta = (seed - pixel) * PixelScale;
                    float distanceSquared = dot(delta, delta);
                    if (distanceSquared < bestDistance) {
                        bestDistance = distanceSquared;
                        best = encoded;
                    }
                }
            }
            gl_FragColor = best;
        }
        """;

    private ScopeLensContour() {}

    static void init() {
        close();
        if (maskProgram != 0) GL20.glDeleteProgram(maskProgram);
        if (seedProgram != 0) GL20.glDeleteProgram(seedProgram);
        if (distanceProgram != 0) GL20.glDeleteProgram(distanceProgram);
        maskProgram = seedProgram = distanceProgram = 0;
        failed = false;
        if (!GLContext.getCapabilities().OpenGL30 || ScopeLensRenderer.isCoreProfile()) return;
        maskProgram = compile(MASK_FRAGMENT);
        seedProgram = compile(SEED_FRAGMENT);
        distanceProgram = compile(DISTANCE_FRAGMENT);
    }

    private static int compile(String fragment) {
        return ScopeLensProgram.compileRaw(VERTEX, fragment, new String[0], new int[0]);
    }

    /** 上游 prepare:49-127；调用方已捕获模板，传入相应的 depth-stencil renderbuffer。 */
    static Lookup prepare(int ocularFramebuffer, int depthStencilRenderbuffer, int stencil, int screenWidth,
        int screenHeight, float minU, float minV, float maxU, float maxV) {
        if (failed || maskProgram == 0
            || seedProgram == 0
            || distanceProgram == 0
            || ocularFramebuffer <= 0
            || depthStencilRenderbuffer <= 0) return null;
        int x = (int) Math.max(0, Math.min(screenWidth, Math.floor((double) minU * screenWidth) - 2));
        int y = (int) Math.max(0, Math.min(screenHeight, Math.floor((double) minV * screenHeight) - 2));
        int right = (int) Math.max(0, Math.min(screenWidth, Math.ceil((double) maxU * screenWidth) + 2));
        int top = (int) Math.max(0, Math.min(screenHeight, Math.ceil((double) maxV * screenHeight) + 2));
        int width = right - x;
        int height = top - y;
        if (width <= 0 || height <= 0) return null;
        float scale = Math.min(1f, (float) MAX_SIZE / Math.max(width, height));
        int mapWidth = Math.min(MAX_SIZE, Math.max(1, (int) Math.ceil(width * scale)));
        int mapHeight = Math.min(MAX_SIZE, Math.max(1, (int) Math.ceil(height * scale)));
        try (ScopeLensRenderer.RenderState ignored = new ScopeLensRenderer.RenderState()) {
            GL13.glActiveTexture(GL13.GL_TEXTURE0);
            if (!MASK.ensure(screenWidth, screenHeight) || !TARGETS[0].ensure(MAX_SIZE, MAX_SIZE)
                || !TARGETS[1].ensure(MAX_SIZE, MAX_SIZE)) return unavailable();
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_DITHER);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glColorMask(true, true, true, true);
            MASK.bind();
            // 同一 packed renderbuffer 同时附着 depth/stencil；只有模板测试，绝不写入。
            GL30.glFramebufferRenderbuffer(
                GL30.GL_FRAMEBUFFER,
                GL30.GL_DEPTH_ATTACHMENT,
                GL30.GL_RENDERBUFFER,
                depthStencilRenderbuffer);
            GL30.glFramebufferRenderbuffer(
                GL30.GL_FRAMEBUFFER,
                GL30.GL_STENCIL_ATTACHMENT,
                GL30.GL_RENDERBUFFER,
                depthStencilRenderbuffer);
            try {
                if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE)
                    return unavailable();
                GL11.glViewport(0, 0, screenWidth, screenHeight);
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL11.glScissor(x, y, width, height);
                GL11.glClearColor(0, 0, 0, 0);
                GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
                GL11.glEnable(GL11.GL_STENCIL_TEST);
                GL11.glStencilMask(0);
                GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
                GL20.glUseProgram(maskProgram);
                GL11.glStencilFunc(GL11.GL_EQUAL, stencil, 0xFF);
                drawQuad();
                GL11.glStencilFunc(GL11.GL_EQUAL, ~stencil & 0xFF, 0xFF);
                drawQuad();
            } finally {
                MASK.bind();
                GL30.glFramebufferRenderbuffer(GL30.GL_FRAMEBUFFER, GL30.GL_DEPTH_ATTACHMENT, GL30.GL_RENDERBUFFER, 0);
                GL30.glFramebufferRenderbuffer(
                    GL30.GL_FRAMEBUFFER,
                    GL30.GL_STENCIL_ATTACHMENT,
                    GL30.GL_RENDERBUFFER,
                    0);
            }
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDisable(GL11.GL_STENCIL_TEST);
            TARGETS[0].bind();
            GL11.glViewport(0, 0, mapWidth, mapHeight);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, MASK.texture);
            GL20.glUseProgram(seedProgram);
            uniform1i(seedProgram, "Sampler0", 0);
            uniform2f(seedProgram, "SourceSize", screenWidth, screenHeight);
            uniform2f(seedProgram, "MapSize", mapWidth, mapHeight);
            GL20.glUniform4f(GL20.glGetUniformLocation(seedProgram, "MaskRect"), x, y, width, height);
            drawQuad();
            int source = 0;
            for (int step = Integer.highestOneBit(Math.max(mapWidth, mapHeight) - 1); step > 0; step >>= 1) {
                flood(source, 1 - source, mapWidth, mapHeight, width, height, step);
                source = 1 - source;
            }
            flood(source, 1 - source, mapWidth, mapHeight, width, height, 1);
            source = 1 - source;
            return new Lookup(TARGETS[source].texture, x, y, width, height, mapWidth, mapHeight);
        }
    }

    private static Lookup unavailable() {
        failed = true;
        GunMod.LOGGER.warn("TACZ: scope contour framebuffer is incomplete; using elliptical lens edges.");
        return null;
    }

    private static void flood(int source, int destination, int width, int height, int pixelWidth, int pixelHeight,
        int step) {
        TARGETS[destination].bind();
        GL11.glViewport(0, 0, width, height);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, TARGETS[source].texture);
        GL20.glUseProgram(distanceProgram);
        uniform1i(distanceProgram, "Sampler0", 0);
        uniform2f(distanceProgram, "MapSize", width, height);
        uniform2f(distanceProgram, "PixelScale", (float) pixelWidth / width, (float) pixelHeight / height);
        uniform1i(distanceProgram, "JumpStep", step);
        drawQuad();
    }

    private static void uniform1i(int program, String name, int value) {
        GL20.glUniform1i(GL20.glGetUniformLocation(program, name), value);
    }

    private static void uniform2f(int program, String name, float x, float y) {
        GL20.glUniform2f(GL20.glGetUniformLocation(program, name), x, y);
    }

    private static void drawQuad() {
        Tessellator tessellator = Tessellator.instance;
        tessellator.startDrawingQuads();
        tessellator.addVertex(-1, -1, 0);
        tessellator.addVertex(1, -1, 0);
        tessellator.addVertex(1, 1, 0);
        tessellator.addVertex(-1, 1, 0);
        tessellator.draw();
    }

    /** 仅渲染线程调用；与上游 close:145-150 相同，只释放 target，保留注册的 shader。 */
    static void close() {
        MASK.destroy();
        for (Target target : TARGETS) target.destroy();
        failed = false;
    }

    record Lookup(int texture, int x, int y, int width, int height, int mapWidth, int mapHeight) {}

    private static final class Target {

        private int framebuffer;
        private int texture;
        private int width;
        private int height;

        boolean ensure(int targetWidth, int targetHeight) {
            if (framebuffer != 0 && width == targetWidth && height == targetHeight) return true;
            destroy();
            framebuffer = GL30.glGenFramebuffers();
            texture = GL11.glGenTextures();
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
            GL11.glTexImage2D(
                GL11.GL_TEXTURE_2D,
                0,
                GL11.GL_RGBA8,
                targetWidth,
                targetHeight,
                0,
                GL11.GL_RGBA,
                GL11.GL_UNSIGNED_BYTE,
                (ByteBuffer) null);
            bind();
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) return false;
            width = targetWidth;
            height = targetHeight;
            return true;
        }

        void bind() {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        }

        void destroy() {
            if (framebuffer != 0) GL30.glDeleteFramebuffers(framebuffer);
            if (texture != 0) GL11.glDeleteTextures(texture);
            framebuffer = texture = width = height = 0;
        }
    }
}
