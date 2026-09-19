package dev.comfyfluffy.spectrart.fsr;

import com.mojang.blaze3d.vulkan.VulkanDevice;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import java.io.IOException;
import java.io.InputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkInstance;

public final class FsrRuntime {
   public static final FsrRuntime INSTANCE = new FsrRuntime();
   private static final String SHIM_NAME = "fsrshim.dll";
   private static final String RUNTIME_NAME = "amd_fidelityfx_vk.dll";
   private static final String PLATFORM_DIR = "windows-x64";
   private FsrLibrary lib;
   private boolean initialized;
   private boolean failed;

   private FsrRuntime() {
   }

   public static boolean platformSupported() {
      String os = System.getProperty("os.name", "").toLowerCase();
      String arch = System.getProperty("os.arch", "").toLowerCase();
      boolean x64 = arch.equals("x86_64") || arch.equals("amd64");
      if (os.contains("win") && x64) {
         try {
            boolean var4;
            try (InputStream probe = FsrRuntime.class.getResourceAsStream("/spectrart/natives/windows-x64/fsrshim.dll")) {
               var4 = probe != null;
            }

            return var4;
         } catch (IOException var8) {
            return false;
         }
      } else {
         return false;
      }
   }

   public synchronized FsrLibrary acquire(VulkanDevice device) {
      if (this.initialized) {
         return this.lib;
      } else if (this.failed) {
         return null;
      } else {
         try {
            this.init(device);
            this.initialized = true;
            return this.lib;
         } catch (Throwable var3) {
            this.failed = true;
            this.lib = null;
            SpectraRtMod.LOGGER.error("FSR shim init failed; FSR upscaling disabled", var3);
            return null;
         }
      }
   }

   public synchronized boolean isInitialized() {
      return this.initialized;
   }

   public FsrLibrary library() {
      return this.lib;
   }

   public synchronized void shutdown() {
      this.initialized = false;
      this.failed = false;
      this.lib = null;
   }

   private void init(VulkanDevice device) {
      if (!platformSupported()) {
         throw new IllegalStateException("FSR natives are not bundled for this platform");
      } else {
         Path shim = extractBundledNative("fsrshim.dll");
         Path runtime = extractBundledNative("amd_fidelityfx_vk.dll");
         if (shim != null && runtime != null) {
            this.lib = FsrLibrary.load(shim);
            VkInstance instance = device.vkDevice().getPhysicalDevice().getInstance();
            MemoryStack stack = MemoryStack.stackPush();

            long gdpa;
            try {
               gdpa = VK10.vkGetInstanceProcAddr(instance, stack.ASCII("vkGetDeviceProcAddr"));
            } catch (Throwable var12) {
               if (stack != null) {
                  try {
                     stack.close();
                  } catch (Throwable var11) {
                     var12.addSuppressed(var11);
                  }
               }

               throw var12;
            }

            if (stack != null) {
               stack.close();
            }

            try (Arena arena = Arena.ofConfined()) {
               int rc = this.lib
                  .init(device.vkDevice().address(), device.vkDevice().getPhysicalDevice().address(), gdpa, wideString(arena, runtime.toString()));
               if (rc != 0) {
                  throw new IllegalStateException("fsrshim_init failed: " + rc);
               }
            }

            SpectraRtMod.LOGGER.info("FSR shim initialized ({})", shim);
         } else {
            throw new IllegalStateException("bundled FSR natives missing (shim=" + shim + " runtime=" + runtime + ")");
         }
      }
   }

   private static MemorySegment wideString(Arena arena, String s) {
      byte[] data = s.getBytes(StandardCharsets.UTF_16LE);
      MemorySegment seg = arena.allocate((long)data.length + 2L);
      MemorySegment.copy(data, 0, seg, ValueLayout.JAVA_BYTE, 0L, data.length);
      seg.set(ValueLayout.JAVA_BYTE, (long)data.length, (byte)0);
      seg.set(ValueLayout.JAVA_BYTE, (long)(data.length + 1), (byte)0);
      return seg;
   }

   private static Path extractBundledNative(String name) {
      Path dir = FabricLoader.getInstance().getGameDir().resolve("spectrart-fsr").resolve("natives").resolve("windows-x64");

      try {
         Files.createDirectories(dir);
         Path dst = dir.resolve(name);
         String resource = "/spectrart/natives/windows-x64/" + name;

         try (InputStream in = FsrRuntime.class.getResourceAsStream(resource)) {
            if (in == null) {
               return null;
            }

            byte[] bytes = in.readAllBytes();
            if (!sameBytes(dst, bytes)) {
               Files.write(dst, bytes);
            }
         }

         return dst;
      } catch (IOException var9) {
         SpectraRtMod.LOGGER.warn("Could not extract bundled FSR native {} to {}", new Object[]{name, dir, var9});
         return null;
      }
   }

   private static boolean sameBytes(Path dst, byte[] bytes) {
      try {
         return Files.size(dst) == (long)bytes.length && Arrays.equals(Files.readAllBytes(dst), bytes);
      } catch (NoSuchFileException var3) {
         return false;
      } catch (IOException var4) {
         return false;
      }
   }
}
