package dev.meowgi.camera;

import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.Handler;
import android.util.Size;
import android.view.Surface;
import java.nio.*;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

/**
 * Adapt a replacement lens to the encoder's original size and mounting angle.
 * Used only for mismatched lenses. All EGL work lives on one worker thread.
 */
final class LensSurface {
  private static final int RECORDABLE_ANDROID = 0x3142;
  private static final int EXTERNAL = GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
  private static final String VERTEX =
      "attribute vec2 position; attribute vec2 uv; varying vec2 sampleAt;"
          + "void main() { gl_Position=vec4(position,0.,1.); sampleAt=uv; }";
  private static final String FRAGMENT =
      "#extension GL_OES_EGL_image_external : require\n"
          + "precision mediump float; varying vec2 sampleAt; uniform samplerExternalOES camera;"
          + "void main() { gl_FragColor=texture2D(camera,sampleAt); }";

  private EGLDisplay display = EGL_NO_DISPLAY;
  private EGLContext context = EGL_NO_CONTEXT;
  private EGLSurface window = EGL_NO_SURFACE;
  private SurfaceTexture camera;
  private Surface surface;
  private int position, uv;
  private final float[] transform = new float[16];
  private final FloatBuffer vertices = buffer(), samples = buffer();

  private static FloatBuffer buffer() {
    return ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
  }

  private static void check(boolean ok) {
    if (!ok) throw new IllegalStateException("Cannot adapt this camera");
  }

  private static int shader(int type, String source) {
    int id = glCreateShader(type);
    glShaderSource(id, source);
    glCompileShader(id);
    int[] ok = new int[1];
    glGetShaderiv(id, GL_COMPILE_STATUS, ok, 0);
    check(ok[0] != 0);
    return id;
  }

  Surface connect(Surface encoder, Size out, Size in, int angle, Handler worker, Runnable error) {
    display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    check(display != EGL_NO_DISPLAY && eglInitialize(display, null, 0, null, 0));
    int[] attrs = {
      EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
      EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, RECORDABLE_ANDROID, 1, EGL_NONE
    };
    EGLConfig[] configs = new EGLConfig[1];
    int[] count = new int[1];
    check(eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0);
    context = eglCreateContext(display, configs[0], EGL_NO_CONTEXT,
        new int[] {EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE}, 0);
    check(context != EGL_NO_CONTEXT);
    window = eglCreateWindowSurface(display, configs[0], encoder, new int[] {EGL_NONE}, 0);
    check(window != EGL_NO_SURFACE && eglMakeCurrent(display, window, window, context));
    int program = glCreateProgram();
    glAttachShader(program, shader(GL_VERTEX_SHADER, VERTEX));
    glAttachShader(program, shader(GL_FRAGMENT_SHADER, FRAGMENT));
    glLinkProgram(program);
    glGetProgramiv(program, GL_LINK_STATUS, count, 0);
    check(count[0] != 0);
    glUseProgram(program);
    position = glGetAttribLocation(program, "position");
    uv = glGetAttribLocation(program, "uv");
    glEnableVertexAttribArray(position);
    glEnableVertexAttribArray(uv);
    glUniform1i(glGetUniformLocation(program, "camera"), 0);
    glViewport(0, 0, out.getWidth(), out.getHeight());
    glClearColor(0, 0, 0, 1);
    LensGeometry.fit(vertices, in.getWidth(), in.getHeight(), out.getWidth(), out.getHeight(), angle);
    glGenTextures(1, count, 0);
    glBindTexture(EXTERNAL, count[0]);
    glTexParameteri(EXTERNAL, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(EXTERNAL, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(EXTERNAL, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(EXTERNAL, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    check(glGetError() == GL_NO_ERROR);
    camera = new SurfaceTexture(count[0]);
    camera.setDefaultBufferSize(in.getWidth(), in.getHeight());
    camera.setOnFrameAvailableListener(
        frame -> {
          if (frame != camera) return;
          try {
            frame.updateTexImage();
            frame.getTransformMatrix(transform);
            LensGeometry.sample(samples, transform);
            glClear(GL_COLOR_BUFFER_BIT);
            glVertexAttribPointer(position, 2, GL_FLOAT, false, 0, vertices);
            glVertexAttribPointer(uv, 2, GL_FLOAT, false, 0, samples);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            check(glGetError() == GL_NO_ERROR);
            EGLExt.eglPresentationTimeANDROID(display, window, frame.getTimestamp());
            check(eglSwapBuffers(display, window));
          } catch (RuntimeException e) {
            frame.setOnFrameAvailableListener(null);
            error.run();
          }
        }, worker);
    surface = new Surface(camera);
    return surface;
  }

  void close() {
    if (surface != null) surface.release();
    if (camera != null) {
      camera.setOnFrameAvailableListener(null);
      camera.release();
      camera = null;
    }
    if (display != EGL_NO_DISPLAY) {
      eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
      if (window != EGL_NO_SURFACE) eglDestroySurface(display, window);
      if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
      eglReleaseThread();
      eglTerminate(display);
    }
  }
}
