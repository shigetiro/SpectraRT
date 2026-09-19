# SpectraRT

**SpectraRT** is an advanced native Vulkan hardware ray-traced and path-traced rendering engine for Minecraft 26.2. It replaces the vanilla rasterization pipeline with true hardware ray tracing, multi-bounce global illumination, volumetric atmospheres, physically-based water simulation, and NVIDIA DLSS Ray Reconstruction while keeping Minecraft's familiar UI and core gameplay completely intact.

![SpectraRT ray-traced Minecraft scene](docs/gallery/2026-07-09_21.25.14.jpg)

---

## Key Features

### 1. Multi-Tier Rendering Modes
* **Full Path Tracing**: Uncompromised visual fidelity with multi-bounce diffuse and specular global illumination, real-time ray-traced reflections, refractions, and emissive lighting.
* **Hybrid Ray Tracing**: Balanced high-performance mode combining rasterized primary geometry with hardware-accelerated RT shadows, reflections, and ambient occlusion for a 2x–4x framerate uplift.
* **Vanilla + DLSS**: Vanilla rasterization accelerated by DLSS Super Resolution for maximum FPS on high-refresh monitors.

### 2. Global Illumination & Lighting
* **Hardware ReSTIR GI**: Reservoir-based Spatio-Temporal Importance Resampling for clean, responsive indirect bounce lighting.
* **Dynamic Colored Emissives**: Colored light propagation from redstone, glowstone, torches, lanterns, amethyst, and handheld lights.
* **Stained Glass Transmission**: Colored light shafts and shadows filtering realistically through stained glass and tinted surfaces.
* **Subsurface Scattering (SSS) & Foliage Translucency**: Realistic light penetration through leaves, grass, crops, and organic blocks.
* **Physical Sun & Moon Models**: Variable angular diameter, soft penumbra shadows, and 3D phase-based lunar illumination.

### 3. Atmospheric & Celestial Engine
* **Dual-Mode Volumetric Clouds**:
  * *Realistic Hierarchical Cumulus*: Multi-layer physical cloud formations with forward Mie scattering, silver linings, and golden-hour sunset color absorption.
  * *SEUS PTGI-style 3D Voxel Clouds*: Minecraft-native cubic block clouds with full volumetric depth and cloud shadows.
* **Aurora Borealis**: Procedural waving geomagnetic curtains across cold biomes with customizable color, speed, and intensity.
* **Deep Space Nebulae & Galaxies**: Procedural H-alpha and O-III emission nebulae, dense starfields, and the Milky Way core in night skies.
* **Atmospheric Scattering & God Rays**: Physically-based Rayleigh and Mie scattering with volumetric sun shafts and height-bounded fog.

### 4. Advanced Water & Fluid Dynamics
* **Multi-Octave Ocean Waves**: Real-time normal displacement with configurable Gerstner spectra and animated moving highlights.
* **Physical Raindrop Ripples**: Dynamic ripple synthesis with smooth birth fade-in and temporal normal isolation.
* **Underwater Optics**: Depth-based color attenuation, underwater sun shafts, refraction, and optical caustics.
* **Overcast-Aware Reflections**: Stable skylight ambient floor ensuring reflections never turn pitch black during rainfall or overcast weather.

### 5. AI Denoising, Upscaling & Frame Generation
* **NVIDIA DLSS 3.5+ Ray Reconstruction (DLSS-RR)**: Replaces traditional spatial/temporal denoisers with an AI model trained on multi-bounce radiance, equipped with clamped motion vectors for stable anti-ghosting.
* **DLSS Frame Generation (DLSS-FG)**: Neural frame interpolation for high-refresh rendering.
* **AMD FidelityFX Super Resolution (FSR 1 & FSR 2)**: Cross-vendor upscaling support.
* **NRD (NVIDIA Real-Time Denoisers)**: Bundled ReBLUR and ReLAX denoiser support.
* **Hardware SER & OMM**: Shader Execution Reordering (EXT_shader_invocation_reorder) and Opacity Micro-Maps for maximum ray-tracing throughput on modern architectures.

### 6. Interactive In-Game GUI & Preview Suite
* **Custom Settings Suite**: Modern categorized tab navigation (General, Ray Tracing, Lighting, Atmosphere, Water, Post-Processing, Performance).
* **Live Split-Screen Visual Previews**: Built-in visual preview cards demonstrating before/after effects directly inside settings.
* **One-Click Presets**: Fast switching between *Performance*, *Balanced*, *Ultra RTX*, and *Cinematic*.
* **Shader Pack Management**: In-game exporter and pack loader (`spectrart-packs/`).
* **F3 Diagnostics**: Real-time exposure, GI method, pipeline backend, and queue latency status overlay.
* **ACES Color Pipeline & HDR10**: Scene-linear ACEScg rendering pipeline, ST.2084/PQ HDR output with paper-white brightness calibration, and 16/32-bit OpenEXR radiance screenshot exporter.

---

## System Requirements

* **Minecraft**: `26.2` (Fabric)
* **Vulkan Support**: Vulkan 1.2+ capable GPU with Vulkan Ray Tracing extensions (`VK_KHR_ray_tracing_pipeline` or `VK_KHR_ray_query`).
* **DLSS Features**: NVIDIA GeForce RTX (20, 30, 40, or newer series) with current Game Ready or Studio drivers.
* **Operating System**:
  * Windows 10/11 64-bit
  * Linux 64-bit (native Wayland session recommended for HDR10 output)
* **Java**: Java 21 or Java 25.

---

## Installation

1. Install **Fabric Loader** for Minecraft `26.2`.
2. Install **Fabric API**.
3. Place `spectrart-0.1.0.jar` into your Minecraft `.minecraft/mods` directory.
4. Launch the game using the Vulkan graphics backend.
5. (Recommended) Install a LabPBR-compatible resource pack (such as [SPBR](https://modrinth.com/resourcepack/spbr)) for PBR materials, normal maps, and roughness textures.
6. Open **Video Settings** -> **SpectraRT Settings** to select your render tier and customize settings.

---

## Performance & Launch Arguments

To ensure optimal thread stack allocation for DLSS/Vulkan and smooth memory pooling, the following JVM launch arguments are recommended:

```text
-Xss16m -XX:+UseCompactObjectHeaders -XX:+AlwaysPreTouch -XX:+UseStringDeduplication -XX:+UseZGC
```

> **Note for Linux Users**: When HDR is enabled on Linux, SpectraRT automatically connects via GLFW's native Wayland backend to access the required HDR10/PQ surface format.

---

## Configuration

Configuration is stored in `config/spectrart.toml`. You can edit it directly with any text editor or tune all values in real time through the in-game GUI:

* `render-tier`: `FULL_PATH_TRACING`, `HYBRID_RT`, or `VANILLA_RASTER`
* `composite.spp`: Samples per pixel (1–4)
* `composite.max-bounces`: Secondary path tracing bounces (1–8)
* `clouds.style`: `VOLUMETRIC_REALISTIC` or `SEUS_BLOCKY`
* `dlss-rr.mode`: DLSS quality level (`OFF`, `PERFORMANCE`, `BALANCED`, `QUALITY`, `DLAA`, `ULTRA_PERFORMANCE`)
* `hdr.enabled`: High Dynamic Range toggle

---

## License & Credits

* SpectraRT project-owned source code and documentation are licensed under the **GNU Lesser General Public License v3.0 or later** ([LICENSE.md](LICENSE.md)).
* Bundled NVIDIA DLSS / NGX SDK binaries are distributed under NVIDIA's SDK license terms. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
