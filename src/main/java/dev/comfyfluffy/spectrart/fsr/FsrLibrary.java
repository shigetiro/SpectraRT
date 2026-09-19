package dev.comfyfluffy.spectrart.fsr;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

public final class FsrLibrary {
   private static final Linker LINKER = Linker.nativeLinker();
   private final MethodHandle init;
   private final MethodHandle createUpscaler;
   private final MethodHandle destroyUpscaler;
   private final MethodHandle dispatchUpscale;
   private final MethodHandle configureUpscale;
   private final MethodHandle createFg;
   private final MethodHandle destroyFg;
   private final MethodHandle fgPrepare;
   private final MethodHandle fgGenerate;
   private final MethodHandle queryRenderSize;
   private final MethodHandle queryJitterPhaseCount;
   private final MethodHandle queryJitterOffset;
   private final MethodHandle lastResult;

   private FsrLibrary(SymbolLookup lookup) {
      this.init = handle(
         lookup,
         "fsrshim_init",
         FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.JAVA_LONG, ValueLayout.ADDRESS)
      );
      this.createUpscaler = handle(
         lookup,
         "fsrshim_create_upscaler",
         FunctionDescriptor.of(
            ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT
         )
      );
      this.destroyUpscaler = handle(lookup, "fsrshim_destroy_upscaler", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
      this.dispatchUpscale = handle(
         lookup,
         "fsrshim_dispatch_upscale",
         FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT
         )
      );
      this.configureUpscale = handle(
         lookup, "fsrshim_configure_upscale", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_FLOAT)
      );
      this.createFg = handle(
         lookup,
         "fsrshim_create_fg",
         FunctionDescriptor.of(
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT
         )
      );
      this.destroyFg = handle(lookup, "fsrshim_destroy_fg", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
      this.fgPrepare = handle(
         lookup,
         "fsrshim_fg_prepare",
         FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_FLOAT,
            ValueLayout.JAVA_LONG,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS,
            ValueLayout.ADDRESS
         )
      );
      this.fgGenerate = handle(
         lookup,
         "fsrshim_fg_generate",
         FunctionDescriptor.of(
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.ADDRESS,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_LONG,
            ValueLayout.JAVA_INT,
            ValueLayout.JAVA_INT
         )
      );
      this.queryRenderSize = handle(
         lookup,
         "fsrshim_query_render_size",
         FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
      );
      this.queryJitterPhaseCount = handle(
         lookup,
         "fsrshim_query_jitter_phase_count",
         FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS)
      );
      this.queryJitterOffset = handle(
         lookup,
         "fsrshim_query_jitter_offset",
         FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS)
      );
      this.lastResult = handle(lookup, "fsrshim_last_result", FunctionDescriptor.of(ValueLayout.JAVA_INT));
   }

   public static FsrLibrary load(Path dll) {
      return new FsrLibrary(SymbolLookup.libraryLookup(dll, Arena.global()));
   }

   private static MethodHandle handle(SymbolLookup lookup, String name, FunctionDescriptor desc) {
      return LINKER.downcallHandle(lookup.find(name).orElseThrow(() -> new IllegalStateException("fsrshim missing export " + name)), desc);
   }

   public int init(long vkDevice, long vkPhysicalDevice, long vkDeviceProcAddr, MemorySegment runtimePath) {
      try {
         return (int)this.init.invokeExact((long)vkDevice, (long)vkPhysicalDevice, (long)vkDeviceProcAddr, (MemorySegment)runtimePath);
      } catch (Throwable var9) {
         throw new RuntimeException("fsrshim_init failed", var9);
      }
   }

   public MemorySegment createUpscaler(int maxRenderWidth, int maxRenderHeight, int displayWidth, int displayHeight, int flags) {
      try {
         return (MemorySegment)this.createUpscaler.invokeExact((int)maxRenderWidth, (int)maxRenderHeight, (int)displayWidth, (int)displayHeight, (int)flags);
      } catch (Throwable var7) {
         throw new RuntimeException("fsrshim_create_upscaler failed", var7);
      }
   }

   public int destroyUpscaler(MemorySegment handle) {
      try {
         return (int)this.destroyUpscaler.invokeExact((MemorySegment)handle);
      } catch (Throwable var3) {
         throw new RuntimeException("fsrshim_destroy_upscaler failed", var3);
      }
   }

   public int dispatchUpscale(
      MemorySegment handle,
      long cmd,
      long colorImage,
      int colorFormat,
      long depthImage,
      int depthFormat,
      long mvImage,
      int mvFormat,
      long reactiveImage,
      int reactiveFormat,
      long outImage,
      int outFormat,
      int renderWidth,
      int renderHeight,
      int upscaleWidth,
      int upscaleHeight,
      float jitterX,
      float jitterY,
      float frameTimeMs,
      int reset,
      float cameraNear,
      float cameraFar,
      float cameraFovY
   ) {
      try {
         return (int)this.dispatchUpscale
            .invokeExact(
               (MemorySegment)handle,
               (long)cmd,
               (long)colorImage,
               (int)colorFormat,
               (long)depthImage,
               (int)depthFormat,
               (long)mvImage,
               (int)mvFormat,
               (long)reactiveImage,
               (int)reactiveFormat,
               (long)outImage,
               (int)outFormat,
               (int)renderWidth,
               (int)renderHeight,
               (int)upscaleWidth,
               (int)upscaleHeight,
               (float)jitterX,
               (float)jitterY,
               (float)frameTimeMs,
               (int)reset,
               (float)cameraNear,
               (float)cameraFar,
               (float)cameraFovY
            );
      } catch (Throwable var31) {
         throw new RuntimeException("fsrshim_dispatch_upscale failed", var31);
      }
   }

   public int configureUpscale(MemorySegment handle, int key, float value) {
      try {
         return (int)this.configureUpscale.invokeExact((MemorySegment)handle, (int)key, (float)value);
      } catch (Throwable var5) {
         throw new RuntimeException("fsrshim_configure_upscale failed", var5);
      }
   }

   public MemorySegment createFg(int maxRenderWidth, int maxRenderHeight, int displayWidth, int displayHeight, int backBufferFormat, int flags) {
      try {
         return (MemorySegment)this.createFg
            .invokeExact((int)maxRenderWidth, (int)maxRenderHeight, (int)displayWidth, (int)displayHeight, (int)backBufferFormat, (int)flags);
      } catch (Throwable var8) {
         throw new RuntimeException("fsrshim_create_fg failed", var8);
      }
   }

   public int destroyFg(MemorySegment handle) {
      try {
         return (int)this.destroyFg.invokeExact((MemorySegment)handle);
      } catch (Throwable var3) {
         throw new RuntimeException("fsrshim_destroy_fg failed", var3);
      }
   }

   public int fgPrepare(
      MemorySegment handle,
      long cmd,
      long depthImage,
      int depthFormat,
      long mvImage,
      int mvFormat,
      int renderWidth,
      int renderHeight,
      float jitterX,
      float jitterY,
      float frameTimeMs,
      float cameraNear,
      float cameraFar,
      float cameraFovY,
      long frameId,
      MemorySegment camPos3,
      MemorySegment camUp3,
      MemorySegment camRight3,
      MemorySegment camForward3
   ) {
      try {
         return (int)this.fgPrepare
            .invokeExact(
               (MemorySegment)handle,
               (long)cmd,
               (long)depthImage,
               (int)depthFormat,
               (long)mvImage,
               (int)mvFormat,
               (int)renderWidth,
               (int)renderHeight,
               (float)jitterX,
               (float)jitterY,
               (float)frameTimeMs,
               (float)cameraNear,
               (float)cameraFar,
               (float)cameraFovY,
               (long)frameId,
               (MemorySegment)camPos3,
               (MemorySegment)camUp3,
               (MemorySegment)camRight3,
               (MemorySegment)camForward3
            );
      } catch (Throwable var25) {
         throw new RuntimeException("fsrshim_fg_prepare failed", var25);
      }
   }

   public int fgGenerate(
      MemorySegment handle,
      long cmd,
      long presentImage,
      int presentFormat,
      MemorySegment outImages,
      int outFormat,
      int numGeneratedFrames,
      int width,
      int height,
      long frameId,
      int transferFunction,
      int reset
   ) {
      try {
         return (int)this.fgGenerate
            .invokeExact(
               (MemorySegment)handle,
               (long)cmd,
               (long)presentImage,
               (int)presentFormat,
               (MemorySegment)outImages,
               (int)outFormat,
               (int)numGeneratedFrames,
               (int)width,
               (int)height,
               (long)frameId,
               (int)transferFunction,
               (int)reset
            );
      } catch (Throwable var17) {
         throw new RuntimeException("fsrshim_fg_generate failed", var17);
      }
   }

   public int queryRenderSize(int qualityMode, int displayWidth, int displayHeight, MemorySegment outRenderWidth, MemorySegment outRenderHeight) {
      try {
         return (int)this.queryRenderSize
            .invokeExact((int)qualityMode, (int)displayWidth, (int)displayHeight, (MemorySegment)outRenderWidth, (MemorySegment)outRenderHeight);
      } catch (Throwable var7) {
         throw new RuntimeException("fsrshim_query_render_size failed", var7);
      }
   }

   public int queryJitterPhaseCount(int renderWidth, int displayWidth, MemorySegment outPhaseCount) {
      try {
         return (int)this.queryJitterPhaseCount.invokeExact((int)renderWidth, (int)displayWidth, (MemorySegment)outPhaseCount);
      } catch (Throwable var5) {
         throw new RuntimeException("fsrshim_query_jitter_phase_count failed", var5);
      }
   }

   public int queryJitterOffset(int index, int phaseCount, MemorySegment outX, MemorySegment outY) {
      try {
         return (int)this.queryJitterOffset.invokeExact((int)index, (int)phaseCount, (MemorySegment)outX, (MemorySegment)outY);
      } catch (Throwable var6) {
         throw new RuntimeException("fsrshim_query_jitter_offset failed", var6);
      }
   }

   public int lastResult() {
      try {
         return (int)this.lastResult.invokeExact();
      } catch (Throwable var2) {
         throw new RuntimeException("fsrshim_last_result failed", var2);
      }
   }
}
