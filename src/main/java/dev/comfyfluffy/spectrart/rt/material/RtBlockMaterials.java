package dev.comfyfluffy.spectrart.rt.material;

import com.mojang.blaze3d.platform.NativeImage;
import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.SpectraRtMod;
import dev.comfyfluffy.spectrart.mixin.SpriteContentsAccessor;
import dev.comfyfluffy.spectrart.mixin.TextureAtlasAccessor;
import dev.comfyfluffy.spectrart.rt.RtContext;
import dev.comfyfluffy.spectrart.rt.pipeline.RtPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.ARGB;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Compiles block and entity LabPBR inputs into canonical pages with explicit semantic mip chains. */
public final class RtBlockMaterials {
    public static final RtBlockMaterials INSTANCE = new RtBlockMaterials();

    // Entry.features uses the shared MaterialHeader feature bits (RtMaterialRegistry.FEATURE_*).

    private static final int DEFAULT_PAGE_SIZE = 2048;
    private static final int MAX_PAGE_SIZE = 8192;
    private static final int GUTTER = 8;
    private static final int MAX_VALID_LOD = 3;
    private static final int PACK_ALIGNMENT = 1 << MAX_VALID_LOD;

    private final Map<TextureAtlasSprite, Entry> entries = new IdentityHashMap<>();
    // Logical full-texture/sprite name (entity/zombie/zombie or entity/chest/normal) to canonical page
    // mapping. Unlike block entries, albedo UVs are filled by
    // the material-table registry: full textures use [0,1], atlas sprites append their actual atlas rect.
    private final Map<Identifier, Entry> resourceEntries = new HashMap<>();
    private final List<Page> pages = new ArrayList<>();
    private Entry fallback;
    private boolean loggedFailure;

    private RtBlockMaterials() {
    }

    /** Immutable per-sprite page mapping consumed by the material registry. */
    public record Entry(int features, int pageIndex, int maxLod,
                        float materialU, float materialV, float materialDu, float materialDv,
                        float albedoU, float albedoV, float albedoInvDu, float albedoInvDv,
                        RtMaterialDesc.EmissionSummary emissionSummary, RtEmissionGrid emissionGrid) {
    }

    private record Page(RtMaterialPageTexture surface0, RtMaterialPageTexture normalAo,
                        RtMaterialPageTexture surface1, int index) {
        void destroy() {
            surface0.destroy();
            normalAo.destroy();
            surface1.destroy();
        }
    }

    private static final class Candidate {
        final TextureAtlasSprite sprite;
        final Identifier name;
        final Identifier albedoLocation;
        final int features;
        final Identifier specLocation;
        final Identifier normalLocation;
        final int width;
        final int height;
        int page;
        int x;
        int y;
        RtMaterialDesc.EmissionSummary emissionSummary = RtMaterialDesc.EmissionSummary.NONE;
        RtEmissionGrid emissionGrid;

        Candidate(TextureAtlasSprite sprite, Identifier name, Identifier albedoLocation, int features,
                  Identifier specLocation, Identifier normalLocation, int width, int height) {
            this.sprite = sprite;
            this.name = name;
            this.albedoLocation = albedoLocation;
            this.features = features;
            this.specLocation = specLocation;
            this.normalLocation = normalLocation;
            this.width = width;
            this.height = height;
        }

        boolean blockSprite() {
            return sprite != null;
        }
    }

    private static final class LayoutPage {
        final int size;
        int x;
        int y;
        int rowHeight;

        LayoutPage(int size, boolean reserveFallback) {
            this.size = size;
            if (reserveFallback) y = align(1 + 2 * GUTTER, PACK_ALIGNMENT);
        }

        boolean place(Candidate candidate) {
            int cellWidth = align(candidate.width + 2 * GUTTER, PACK_ALIGNMENT);
            int cellHeight = align(candidate.height + 2 * GUTTER, PACK_ALIGNMENT);
            if (cellWidth > size || cellHeight > size) return false;
            if (x + cellWidth > size) {
                x = 0;
                y += rowHeight;
                rowHeight = 0;
            }
            if (y + cellHeight > size) return false;
            candidate.x = x + GUTTER;
            candidate.y = y + GUTTER;
            x += cellWidth;
            rowHeight = Math.max(rowHeight, cellHeight);
            return true;
        }
    }

    /** Drop the previous epoch's CPU mappings and GPU pages. Caller owns the idle/reload boundary. */
    public void reset() {
        entries.clear();
        resourceEntries.clear();
        fallback = null;
        for (Page page : pages) page.destroy();
        pages.clear();
    }

    /** Compile, pack, mip, upload, and publish block-atlas plus authored entity material pages. */
    public void prepareAll(RtContext ctx, int materialPageCapacity, RtEmissionSemantics emissionSemantics,
                           RtMaterialOverrides overrides) {
        List<TextureAtlasSprite> sprites = blockSprites();
        List<Candidate> authored = new ArrayList<>();
        int specCount = 0;
        int normalCount = 0;
        int heuristicCount = 0;
        int largest = 1 + 2 * GUTTER;
        for (TextureAtlasSprite sprite : sprites) {
            if (sprite == null) continue;
            Identifier name = sprite.contents().name();
            Identifier spec = findSibling(name, "_s.png", "_specular.png", "_s", "_spec.png");
            Identifier normal = findSibling(name, "_n.png", "_normal.png", "_n", "_norm.png");
            int features = 0;
            if (spec != null) {
                features |= RtMaterialRegistry.FEATURE_SPEC;
                specCount++;
            }
            if (normal != null) {
                features |= RtMaterialRegistry.FEATURE_NORMAL;
                normalCount++;
            }
            // Authored LabPBR owns emission whenever _s exists. Albedo inference is compiled for
            // sprites proven to occur on an emitting block state.
            if (spec == null && emissionSemantics.permits(sprite)) {
                features |= RtMaterialRegistry.FEATURE_HEURISTIC_EMISSION;
                heuristicCount++;
            }
            // Integrated PBR: When PBR is active, ensure block sprites without normal maps get integrated normals
            if (SpectraRtConfig.Rt.Pbr.MODE.get() == SpectraRtConfig.PbrMode.INTEGRATED_AUTO) {
                if (SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS.value()) {
                    features |= RtMaterialRegistry.FEATURE_NORMAL;
                }
            }
            int foliageFeat = detectFoliageFeatures(name.getPath());
            features |= foliageFeat;
            if (features != 0) {
                int maxRes = SpectraRtConfig.Rt.Pbr.MAX_MATERIAL_RESOLUTION.get();
                int width = Math.min(maxRes, sprite.contents().width());
                int height = Math.min(maxRes, sprite.contents().height());
                largest = Math.max(largest, Math.max(width, height) + 2 * GUTTER);
                authored.add(new Candidate(sprite, name, null, features, spec, normal, width, height));
            }
        }
        Map<Identifier, Integer> resourceFeatures = discoverEntityMaterialResources(sprites, overrides);
        for (Map.Entry<Identifier, Integer> discovered : resourceFeatures.entrySet()) {
            Identifier albedo = discovered.getKey();
            int features = discovered.getValue();
            try (NativeImage image = load(albedo)) {
                if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) continue;
                Identifier name = logicalTextureName(albedo);
                int maxRes = SpectraRtConfig.Rt.Pbr.MAX_MATERIAL_RESOLUTION.get();
                int width = Math.min(maxRes, image.getWidth());
                int height = Math.min(maxRes, image.getHeight());
                Identifier spec = siblingTexture(albedo, "_s");
                Identifier normal = siblingTexture(albedo, "_n");
                largest = Math.max(largest, Math.max(width, height) + 2 * GUTTER);
                authored.add(new Candidate(null, name, albedo, features, spec, normal, width, height));
                if ((features & RtMaterialRegistry.FEATURE_SPEC) != 0) specCount++;
                if ((features & RtMaterialRegistry.FEATURE_NORMAL) != 0) normalCount++;
            } catch (Throwable t) {
                warnOnce("RT entity material albedo load failed for " + albedo, t);
            }
        }

        int minPageForLarge = largest >= 256 ? 4096 : DEFAULT_PAGE_SIZE;
        int pageSize = authored.isEmpty() ? 32 : Math.min(MAX_PAGE_SIZE, Math.max(minPageForLarge, nextPowerOfTwo(largest)));
        if (pageSize > MAX_PAGE_SIZE) {
            SpectraRtMod.LOGGER.warn("RT material sprite exceeds canonical page limit ({} > {}); oversized maps use neutral fallback",
                    pageSize, MAX_PAGE_SIZE);
            pageSize = MAX_PAGE_SIZE;
            authored.removeIf(candidate -> candidate.width + 2 * GUTTER > MAX_PAGE_SIZE
                    || candidate.height + 2 * GUTTER > MAX_PAGE_SIZE);
            if (authored.isEmpty()) pageSize = 32;
        }
        authored.sort(Comparator.<Candidate>comparingInt(candidate -> candidate.height).reversed()
                .thenComparing(Comparator.comparingInt((Candidate candidate) -> candidate.width).reversed())
                .thenComparing(candidate -> candidate.name.toString()));

        List<LayoutPage> layouts = new ArrayList<>();
        layouts.add(new LayoutPage(pageSize, true));
        for (Candidate candidate : authored) {
            boolean placed = false;
            for (int i = 0; i < layouts.size(); i++) {
                if (layouts.get(i).place(candidate)) {
                    candidate.page = i;
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                LayoutPage page = new LayoutPage(pageSize, false);
                if (!page.place(candidate)) continue;
                candidate.page = layouts.size();
                layouts.add(page);
            }
        }
        if (layouts.size() > materialPageCapacity) {
            throw new IllegalStateException("RT material pages require " + layouts.size()
                    + " descriptor slots but capacity is " + materialPageCapacity);
        }

        int mipCount = Integer.numberOfTrailingZeros(pageSize) + 1;
        PagePixels[] pagePixels = new PagePixels[layouts.size()];
        for (int pageIndex = 0; pageIndex < layouts.size(); pageIndex++) {
            pagePixels[pageIndex] = new PagePixels(pageSize, mipCount);
        }
        pagePixels[0].writeFallback();
        // Decode + blit in parallel: each candidate owns a disjoint (aligned, gutter-inclusive) cell of
        // its page, so writes never overlap; failures only touch the candidate's own fields.
        authored.parallelStream().forEach(candidate -> {
            try {
                Decoded decoded = decode(candidate);
                candidate.emissionSummary = decoded.emissionSummary();
                candidate.emissionGrid = decoded.emissionGrid();
                pagePixels[candidate.page].write(candidate, decoded.levels());
            } catch (Throwable t) {
                warnOnce("RT canonical material decode failed for " + candidate.name, t);
                candidate.page = -1;
            }
        });
        for (int pageIndex = 0; pageIndex < layouts.size(); pageIndex++) {
            PagePixels pixels = pagePixels[pageIndex];
            pages.add(new Page(
                    new RtMaterialPageTexture(ctx, pageSize, pageSize, pixels.surface0,
                            "material surface0 page " + pageIndex),
                    new RtMaterialPageTexture(ctx, pageSize, pageSize, pixels.normalAo,
                            "material normalAo page " + pageIndex),
                    new RtMaterialPageTexture(ctx, pageSize, pageSize, pixels.surface1,
                            "material surface1 page " + pageIndex),
                    pageIndex));
        }

        float fallbackUv = GUTTER / (float) pageSize;
        fallback = new Entry(0, 0, 0, fallbackUv, fallbackUv,
                1.0f / pageSize, 1.0f / pageSize, 0, 0, 1, 1,
                RtMaterialDesc.EmissionSummary.NONE, null);
        for (TextureAtlasSprite sprite : sprites) {
            if (sprite != null) entries.put(sprite, fallbackFor(sprite));
        }
        for (Candidate candidate : authored) {
            if (candidate.page < 0) continue;
            int maxLod = maxLodFor(candidate.width, candidate.height);
            Entry entry = new Entry(candidate.features, candidate.page, maxLod,
                    candidate.x / (float) pageSize, candidate.y / (float) pageSize,
                    candidate.width / (float) pageSize, candidate.height / (float) pageSize,
                    candidate.blockSprite() ? candidate.sprite.getU0() : 0.0f,
                    candidate.blockSprite() ? candidate.sprite.getV0() : 0.0f,
                    candidate.blockSprite() ? inverseExtent(candidate.sprite.getU1() - candidate.sprite.getU0()) : 1.0f,
                    candidate.blockSprite() ? inverseExtent(candidate.sprite.getV1() - candidate.sprite.getV0()) : 1.0f,
                    candidate.emissionSummary, candidate.emissionGrid);
            if (candidate.blockSprite()) entries.put(candidate.sprite, entry);
            else resourceEntries.put(candidate.name, entry);
        }

        long bytesPerBundle = 0L;
        int w = pageSize;
        for (int mip = 0; mip < mipCount; mip++) {
            bytesPerBundle += (long) w * w * 4L;
            w = Math.max(1, w / 2);
        }
        SpectraRtMod.LOGGER.info("RT canonical material pages: blockSprites={}, entityResources={}, spec={}, normal={}, heuristicEmission={}, pages={}, size={}x{}, validLod<={}, gpuMiB={}",
                sprites.size(), resourceEntries.size(), specCount, normalCount, heuristicCount,
                pages.size(), pageSize, pageSize, MAX_VALID_LOD,
                String.format(java.util.Locale.ROOT, "%.2f", bytesPerBundle * pages.size() * 3.0 / (1024.0 * 1024.0)));
    }

    public void bindPages(RtPipeline pipeline, long sampler) {
        for (Page page : pages) {
            pipeline.setMaterialPage(page.index(), page.surface0().view(), page.normalAo().view(),
                    page.surface1().view(), sampler);
        }
    }

    public Entry entry(TextureAtlasSprite sprite) {
        return entries.getOrDefault(sprite, fallback);
    }

    public Map<TextureAtlasSprite, Entry> preparedEntries() {
        return Collections.unmodifiableMap(new IdentityHashMap<>(entries));
    }

    public Map<Identifier, Entry> preparedResourceEntries() {
        return Collections.unmodifiableMap(new HashMap<>(resourceEntries));
    }

    public void destroy() {
        reset();
    }

    public static int detectFoliageFeatures(String path) {
        if (path == null) return 0;
        String p = path.toLowerCase();
        if (p.contains("grass_block") || p.contains("dirt") || p.contains("podzol") || p.contains("mycelium") || p.contains("path")) {
            return 0;
        }
        if (p.contains("leaves")) {
            return RtMaterialRegistry.FEATURE_WAVING_LEAF;
        } else if (p.contains("vine")) {
            return RtMaterialRegistry.FEATURE_WAVING_VINE;
        } else if (p.contains("short_grass") || p.contains("tall_grass") || p.contains("fern")
                || p.contains("flower") || p.contains("dandelion") || p.contains("poppy")
                || p.contains("tulip") || p.contains("crop") || p.contains("wheat")
                || p.contains("carrot") || p.contains("potato") || p.contains("beetroot")
                || p.contains("sapling") || p.contains("bamboo") || p.contains("sugar_cane")
                || p.contains("lily_pad") || p.contains("bush") || p.contains("sprout")
                || p.contains("roots") || p.contains("fungus") || p.contains("orchid")
                || p.contains("allium") || p.contains("bluet") || p.contains("cornflower")
                || p.contains("rose") || p.contains("sunflower") || p.contains("lilac")
                || p.contains("peony") || p.contains("azalea") || p.contains("dripleaf")
                || p.contains("spore_blossom") || p.contains("cactus") || p.contains("foliage")
                || p.contains("plant")) {
            return RtMaterialRegistry.FEATURE_WAVING_PLANT;
        }
        return 0;
    }

    private Entry fallbackFor(TextureAtlasSprite sprite) {
        int feat = sprite != null ? detectFoliageFeatures(sprite.contents().name().getPath()) : 0;
        return new Entry(feat, fallback.pageIndex(), 0,
                fallback.materialU, fallback.materialV, fallback.materialDu, fallback.materialDv,
                sprite.getU0(), sprite.getV0(), inverseExtent(sprite.getU1() - sprite.getU0()),
                inverseExtent(sprite.getV1() - sprite.getV0()), RtMaterialDesc.EmissionSummary.NONE, null);
    }

    private record Decoded(List<RtMaterialTextureData.Level> levels,
                           RtMaterialDesc.EmissionSummary emissionSummary, RtEmissionGrid emissionGrid) {
    }

    private static float[] applySpectralProfile(String path, float[] linearAlbedo, float[] mask) {
        if (path == null || mask == null || linearAlbedo == null) return linearAlbedo;
        float tr = 1.0f, tg = 1.0f, tb = 1.0f;
        boolean matched = true;
        if (path.contains("copper_lantern") || path.contains("copper_bulb") || path.contains("copper_torch") || path.contains("copper_fire")) {
            tr = 0.08f; tg = 0.95f; tb = 0.52f; // Vibrant Emerald/Teal Green
        } else if (path.contains("soul_lantern") || path.contains("soul_torch") || path.contains("soul_fire") || path.contains("soul_campfire") || path.contains("soul_wall_torch")) {
            tr = 0.04f; tg = 0.68f; tb = 1.00f; // Vibrant Electric Cyan/Blue
        } else if (path.contains("redstone_torch") || path.contains("redstone_block") || path.contains("redstone_wire")) {
            tr = 1.00f; tg = 0.04f; tb = 0.04f; // Vibrant Ruby Red
        } else if (path.contains("amethyst") || path.contains("bud")) {
            tr = 0.85f; tg = 0.15f; tb = 1.00f; // Radiant Magenta/Purple
        } else if (path.contains("lapis_block")) {
            tr = 0.08f; tg = 0.25f; tb = 1.00f; // Deep Sapphire Blue
        } else if (path.contains("sea_lantern") || path.contains("prismarine")) {
            tr = 0.15f; tg = 0.90f; tb = 1.00f; // Luminous Aqua Cyan
        } else if (path.contains("crying_obsidian") || path.contains("respawn_anchor")) {
            tr = 0.65f; tg = 0.08f; tb = 0.95f; // Neon Purple
        } else if (path.contains("sculk")) {
            tr = 0.02f; tg = 0.95f; tb = 0.82f; // Bioluminescent Cyan
        } else if (path.contains("glowstone") || path.contains("shroomlight")) {
            tr = 1.00f; tg = 0.80f; tb = 0.15f; // Golden Yellow
        } else if (path.contains("lantern") || path.contains("torch") || path.contains("fire") || path.contains("campfire") || path.contains("lava")) {
            tr = 1.00f; tg = 0.55f; tb = 0.10f; // Warm Amber/Orange
        } else {
            matched = false;
        }

        if (!matched) return linearAlbedo;

        float[] result = new float[linearAlbedo.length];
        int pixels = mask.length;
        for (int pixel = 0; pixel < pixels; pixel++) {
            int i = pixel * 4;
            float w = Math.max(0.0f, Math.min(1.0f, mask[pixel]));
            float texVal = Math.max(linearAlbedo[i], Math.max(linearAlbedo[i + 1], linearAlbedo[i + 2]));
            // Preserve rich texture detail by scaling the spectral profile by the relative texture luminosity
            float profileR = tr * Math.max(texVal, 0.40f);
            float profileG = tg * Math.max(texVal, 0.40f);
            float profileB = tb * Math.max(texVal, 0.40f);
            result[i]     = linearAlbedo[i]     * (1.0f - w) + profileR * w;
            result[i + 1] = linearAlbedo[i + 1] * (1.0f - w) + profileG * w;
            result[i + 2] = linearAlbedo[i + 2] * (1.0f - w) + profileB * w;
            result[i + 3] = linearAlbedo[i + 3];
        }
        return result;
    }

    /** Reduce a per-texel emission mask to the light collector's summary grid (premultiplied by albedo). */
    private static RtEmissionGrid emissionGrid(float[] linearAlbedo, float[] mask, int width, int height) {
        RtEmissionGrid.Builder builder = new RtEmissionGrid.Builder(width, height);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = y * width + x;
                float weight = Math.max(0.0f, Math.min(1.0f, mask[pixel]));
                int i = pixel * 4;
                builder.add(x, y, linearAlbedo[i] * weight, linearAlbedo[i + 1] * weight,
                        linearAlbedo[i + 2] * weight, weight);
            }
        }
        return builder.build();
    }

    static final class IntegratedMaterial {
        final float roughness;
        final float metalness;
        final float f0r, f0g, f0b;
        final float sss;

        IntegratedMaterial(float roughness, float metalness, float f0r, float f0g, float f0b, float sss) {
            this.roughness = roughness;
            this.metalness = metalness;
            this.f0r = f0r;
            this.f0g = f0g;
            this.f0b = f0b;
            this.sss = sss;
        }
    }

    private static IntegratedMaterial evaluateIntegratedMaterial(String path, float ar, float ag, float ab) {
        if (path == null) path = "";
        String p = path.toLowerCase();

        // 1. Precious & Structural Metals (Physical Fresnel + Sharp Specular)
        if (p.contains("gold_block") || p.contains("bell") || p.contains("lightning_rod")) {
            return new IntegratedMaterial(0.05f, 1.0f, 1.00f, 0.78f, 0.34f, 0.0f); // Gold
        } else if (p.contains("iron_block") || p.contains("iron_door") || p.contains("iron_trapdoor") 
                || p.contains("iron_bars") || p.contains("anvil") || p.contains("chain") 
                || p.contains("cauldron") || p.contains("hopper") || p.contains("rail") || p.contains("minecart")) {
            return new IntegratedMaterial(0.08f, 1.0f, 0.78f, 0.78f, 0.78f, 0.0f); // Polished Iron
        } else if (p.contains("copper")) {
            float oxRough = (p.contains("oxidized") ? 0.65f : (p.contains("weathered") ? 0.45f : (p.contains("exposed") ? 0.28f : 0.12f)));
            float oxMetal = p.contains("oxidized") ? 0.1f : 1.0f;
            return new IntegratedMaterial(oxRough, oxMetal, 0.95f, 0.64f, 0.54f, 0.0f); // Copper
        } else if (p.contains("netherite_block")) {
            return new IntegratedMaterial(0.10f, 1.0f, 0.38f, 0.35f, 0.40f, 0.0f); // Netherite
        } else if (p.contains("raw_iron_block") || p.contains("raw_gold_block") || p.contains("raw_copper_block")) {
            return new IntegratedMaterial(0.30f, 0.85f, ar, ag, ab, 0.0f);

        // 2. High-Gloss Crystals & Glass (Crystalline Specular)
        } else if (p.contains("diamond_block")) {
            return new IntegratedMaterial(0.03f, 0.0f, 0.08f, 0.08f, 0.08f, 0.0f);
        } else if (p.contains("emerald_block")) {
            return new IntegratedMaterial(0.04f, 0.0f, 0.07f, 0.07f, 0.07f, 0.0f);
        } else if (p.contains("lapis_block")) {
            return new IntegratedMaterial(0.14f, 0.0f, 0.05f, 0.05f, 0.05f, 0.0f);
        } else if (p.contains("amethyst")) {
            return new IntegratedMaterial(0.06f, 0.0f, 0.06f, 0.06f, 0.06f, 0.0f);
        } else if (p.contains("obsidian") || p.contains("crying_obsidian")) {
            return new IntegratedMaterial(0.06f, 0.0f, 0.05f, 0.05f, 0.05f, 0.0f);
        } else if (p.contains("packed_ice") || p.contains("blue_ice") || p.contains("ice")) {
            return new IntegratedMaterial(0.02f, 0.0f, 0.025f, 0.025f, 0.025f, 0.0f);
        } else if (p.contains("glass")) {
            return new IntegratedMaterial(0.01f, 0.0f, 0.04f, 0.04f, 0.04f, 0.0f);
        } else if (p.contains("glazed_terracotta")) {
            return new IntegratedMaterial(0.05f, 0.0f, 0.05f, 0.05f, 0.05f, 0.0f);
        } else if (p.contains("polished_") || p.contains("smooth_") || p.contains("quartz")) {
            return new IntegratedMaterial(0.12f, 0.0f, 0.04f, 0.04f, 0.04f, 0.0f);

        // 3. Foliage & Cutout Vegetation (Diffuse with Subsurface Scattering)
        } else if (p.contains("short_grass") || p.contains("tall_grass") || p.contains("fern") 
                || p.contains("leaves") || p.contains("foliage") || p.contains("flower") 
                || p.contains("dandelion") || p.contains("poppy") || p.contains("tulip") 
                || p.contains("crop") || p.contains("wheat") || p.contains("carrot") || p.contains("potato")
                || p.contains("sapling") || p.contains("bamboo") || p.contains("sugar_cane") || p.contains("lily_pad") || p.contains("vine")) {
            return new IntegratedMaterial(0.85f, 0.0f, 0.035f, 0.035f, 0.035f, 0.75f);

        // 4. Wood & Tree Bark
        } else if (p.contains("log") || p.contains("wood") || p.contains("stem") || p.contains("hyphae") || p.contains("planks")) {
            return new IntegratedMaterial(0.65f, 0.0f, 0.04f, 0.04f, 0.04f, 0.0f);

        // 5. Stone, Bricks & Masonry
        } else if (p.contains("stone") || p.contains("cobblestone") || p.contains("deepslate") || p.contains("andesite") 
                || p.contains("diorite") || p.contains("granite") || p.contains("brick") || p.contains("terracotta")
                || p.contains("prismarine") || p.contains("basalt") || p.contains("blackstone") || p.contains("tuff")) {
            return new IntegratedMaterial(0.75f, 0.0f, 0.04f, 0.04f, 0.04f, 0.0f);

        // 6. Default Terrain / Solids (Clean Non-Metals)
        } else {
            return new IntegratedMaterial(0.85f, 0.0f, 0.04f, 0.04f, 0.04f, 0.0f);
        }
    }

    private static void computeSobelNormals(float[] linearAlbedo, float[] normalAo, int width, int height) {
        float intensity = 3.5f;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = (y * width + x) * 4;
                float lumTL = getLum(linearAlbedo, x - 1, y - 1, width, height);
                float lumT  = getLum(linearAlbedo, x,     y - 1, width, height);
                float lumTR = getLum(linearAlbedo, x + 1, y - 1, width, height);
                float lumL  = getLum(linearAlbedo, x - 1, y,     width, height);
                float lumR  = getLum(linearAlbedo, x + 1, y,     width, height);
                float lumBL = getLum(linearAlbedo, x - 1, y + 1, width, height);
                float lumB  = getLum(linearAlbedo, x,     y + 1, width, height);
                float lumBR = getLum(linearAlbedo, x + 1, y + 1, width, height);

                // Normal gradient: pointing outward away from height peaks
                // When center is brighter than right (L > R), right slope points to the right (+X)
                float dX = ((lumTL + 2.0f * lumL + lumBL) - (lumTR + 2.0f * lumR + lumBR)) * intensity;
                // In texture space, top is y-1, bottom is y+1. When center is brighter than top (B > T), top slope points up (+Y)
                float dY = ((lumBL + 2.0f * lumB + lumBR) - (lumTL + 2.0f * lumT + lumTR)) * intensity;
                float dZ = 1.0f;

                float len = (float) Math.sqrt(dX * dX + dY * dY + dZ * dZ);
                float nx = dX / len;
                float ny = dY / len;
                float nz = dZ / len;

                normalAo[i]     = nx * 0.5f + 0.5f;
                normalAo[i + 1] = ny * 0.5f + 0.5f;
                // Cavity AO estimation in blue and height estimation in alpha
                float localMean = (lumTL + lumT + lumTR + lumL + lumR + lumBL + lumB + lumBR) * 0.125f;
                float centerLum = getLum(linearAlbedo, x, y, width, height);
                float cavity = Math.clamp(1.0f + (centerLum - localMean) * 1.5f, 0.35f, 1.0f);
                normalAo[i + 2] = cavity;
                normalAo[i + 3] = centerLum;
            }
        }
    }

    private static float getLum(float[] linearAlbedo, int x, int y, int width, int height) {
        int cx = (x + width) % width;
        int cy = (y + height) % height;
        int i = (cy * width + cx) * 4;
        return linearAlbedo[i] * 0.2126f + linearAlbedo[i + 1] * 0.7152f + linearAlbedo[i + 2] * 0.0722f;
    }

    public static int getR(int pixel) {
        return (pixel >> 16) & 0xFF;
    }

    public static int getG(int pixel) {
        return (pixel >> 8) & 0xFF;
    }

    public static int getB(int pixel) {
        return pixel & 0xFF;
    }

    public static int getA(int pixel) {
        return (pixel >> 24) & 0xFF;
    }

    private static Decoded decode(Candidate candidate) throws Exception {
        NativeImage spec = (candidate.features & RtMaterialRegistry.FEATURE_SPEC) != 0
                ? load(candidate.specLocation) : null;
        NativeImage normal = (candidate.features & RtMaterialRegistry.FEATURE_NORMAL) != 0
                ? load(candidate.normalLocation) : null;
        NativeImage resourceAlbedo = candidate.blockSprite() ? null : load(candidate.albedoLocation);
        try {
            int width = candidate.width;
            int height = candidate.height;
            float[] surface0 = new float[width * height * 4];
            float[] normalAo = new float[surface0.length];
            float[] surface1 = new float[surface0.length];
            float[] linearAlbedo = new float[surface0.length];
            float[] authoredEmission = spec != null ? new float[width * height] : null;
            NativeImage albedo = candidate.blockSprite()
                    ? ((SpriteContentsAccessor) candidate.sprite.contents()).spectrart$originalImage()
                    : resourceAlbedo;
            String spritePath = candidate.name != null ? candidate.name.getPath() : "";
            boolean isOldPbr = SpectraRtConfig.Rt.Pbr.FORMAT.get() == SpectraRtConfig.PbrFormat.OLD_PBR_SEUS;

            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int i = (y * width + x) * 4;
                    int albedoPixel = albedo != null ? sample(albedo, x, y, width, height, candidate.blockSprite()) : -1;
                    float ar = RtMaterialTextureData.srgbToLinear(getR(albedoPixel));
                    float ag = RtMaterialTextureData.srgbToLinear(getG(albedoPixel));
                    float ab = RtMaterialTextureData.srgbToLinear(getB(albedoPixel));
                    float aa = getA(albedoPixel) / 255.0f;
                    linearAlbedo[i] = ar;
                    linearAlbedo[i + 1] = ag;
                    linearAlbedo[i + 2] = ab;
                    linearAlbedo[i + 3] = aa;
                    if (spec != null) {
                        int pixel = sample(spec, x, y, width, height, candidate.blockSprite());
                        float sR = getR(pixel) / 255.0f; // Smoothness
                        float sG = getG(pixel) / 255.0f; // Reflectance / Metalness
                        float sB = getB(pixel) / 255.0f; // Porosity / SSS
                        float sA = getA(pixel) / 255.0f; // Emission
                        RtLabPbr.Specular decoded = isOldPbr
                                ? RtLabPbr.decodeOldPbr(sR, sG, sB, sA, ar, ag, ab)
                                : RtLabPbr.decodeSpec(sR, sG, sB, sA, ar, ag, ab);
                        surface0[i] = decoded.roughness();
                        surface0[i + 1] = decoded.metalness();
                        surface0[i + 2] = decoded.emission();
                        authoredEmission[y * width + x] = decoded.emission() * aa;
                        surface0[i + 3] = decoded.sss();
                        surface1[i] = decoded.f0r();
                        surface1[i + 1] = decoded.f0g();
                        surface1[i + 2] = decoded.f0b();
                    } else {
                        // Integrated PBR (Auto Material heuristics for vanilla textures)
                        IntegratedMaterial integrated = evaluateIntegratedMaterial(spritePath, ar, ag, ab);
                        surface0[i] = integrated.roughness;
                        surface0[i + 1] = integrated.metalness;
                        surface0[i + 2] = 0.0f; // Emission handled by heuristic below
                        surface0[i + 3] = integrated.sss;
                        surface1[i] = integrated.f0r;
                        surface1[i + 1] = integrated.f0g;
                        surface1[i + 2] = integrated.f0b;
                    }
                    if (normal != null) {
                        int pixel = sample(normal, x, y, width, height, candidate.blockSprite());
                        float nx = getR(pixel) / 127.5f - 1.0f;
                        float ny = getG(pixel) / 127.5f - 1.0f;
                        float lengthSq = nx * nx + ny * ny;
                        if (lengthSq > 1.0f) {
                            float invLength = 1.0f / (float) Math.sqrt(lengthSq);
                            nx *= invLength;
                            ny *= invLength;
                        }
                        normalAo[i] = nx * 0.5f + 0.5f;
                        normalAo[i + 1] = ny * 0.5f + 0.5f;
                        normalAo[i + 2] = getB(pixel) / 255.0f;
                        normalAo[i + 3] = getA(pixel) / 255.0f;
                    } else {
                        normalAo[i] = normalAo[i + 1] = 0.5f;
                        normalAo[i + 2] = 1.0f;
                        normalAo[i + 3] = 1.0f;
                    }
                }
            }

            // Generate procedural Sobel normals if no normal map is authored
            // Exclude foliage, leaves, and cutouts to prevent severe normal distortion along alpha edges
            boolean isFoliageOrCutout = spritePath.contains("leaves") || spritePath.contains("foliage")
                    || spritePath.contains("grass") || spritePath.contains("fern") || spritePath.contains("flower")
                    || spritePath.contains("dandelion") || spritePath.contains("poppy") || spritePath.contains("tulip")
                    || spritePath.contains("crop") || spritePath.contains("wheat") || spritePath.contains("carrot")
                    || spritePath.contains("potato") || spritePath.contains("sapling") || spritePath.contains("vine")
                    || spritePath.contains("lily_pad") || spritePath.contains("bamboo") || spritePath.contains("sugar_cane");
            if (normal == null && !isFoliageOrCutout
                    && SpectraRtConfig.Rt.Pbr.MODE.get() == SpectraRtConfig.PbrMode.INTEGRATED_AUTO
                    && SpectraRtConfig.Rt.Pbr.INTEGRATED_NORMALS.value()) {
                computeSobelNormals(linearAlbedo, normalAo, width, height);
            }
            RtMaterialDesc.EmissionSummary emissionSummary = RtMaterialDesc.EmissionSummary.NONE;
            RtEmissionGrid grid = null;
            if (spec != null) {
                float[] tintedAlbedo = applySpectralProfile(spritePath, linearAlbedo, authoredEmission);
                emissionSummary = RtEmissionHeuristic.summarize(tintedAlbedo, authoredEmission);
                grid = emissionGrid(tintedAlbedo, authoredEmission, width, height);
            }
            boolean heuristic = (candidate.features & RtMaterialRegistry.FEATURE_HEURISTIC_EMISSION) != 0;
            if (heuristic) {
                boolean isSolidEmissive = (spritePath.contains("redstone_block") && SpectraRtConfig.Rt.Gi.EMISSIVE_REDSTONE.value())
                        || (spritePath.contains("lapis_block") && SpectraRtConfig.Rt.Gi.EMISSIVE_LAPIS.value())
                        || (spritePath.contains("amethyst_block") && SpectraRtConfig.Rt.Gi.EMISSIVE_AMETHYST.value())
                        || spritePath.contains("sculk");
                float[] mask;
                if (isSolidEmissive) {
                    mask = new float[width * height];
                    for (int pixel = 0; pixel < mask.length; pixel++) {
                        int i = pixel * 4;
                        float texVal = Math.max(linearAlbedo[i], Math.max(linearAlbedo[i + 1], linearAlbedo[i + 2]));
                        mask[pixel] = Math.max(0.0f, Math.min(1.0f, linearAlbedo[i + 3] * (0.65f + 0.35f * texVal)));
                    }
                } else {
                    RtEmissionHeuristic.Result emission = RtEmissionHeuristic.compile(linearAlbedo);
                    mask = emission.mask();
                }
                for (int pixel = 0; pixel < mask.length; pixel++) {
                    surface0[pixel * 4 + 2] = mask[pixel];
                }
                float[] tintedAlbedo = applySpectralProfile(spritePath, linearAlbedo, mask);
                emissionSummary = RtEmissionHeuristic.summarize(tintedAlbedo, mask);
                grid = emissionGrid(tintedAlbedo, mask, width, height);
            }
            int maxLod = maxLodFor(width, height);
            return new Decoded(RtMaterialTextureData.mipChain(new RtMaterialTextureData.Level(width, height,
                    surface0, normalAo, surface1), maxLod), emissionSummary, grid);
        } finally {
            if (spec != null) spec.close();
            if (normal != null) normal.close();
            if (resourceAlbedo != null) resourceAlbedo.close();
        }
    }

    private static final class PagePixels {
        final List<byte[]> surface0;
        final List<byte[]> normalAo;
        final List<byte[]> surface1;
        final int pageSize;

        PagePixels(int pageSize, int mipCount) {
            this.pageSize = pageSize;
            surface0 = allocate(pageSize, mipCount, 255, 0, 0, 0);
            normalAo = allocate(pageSize, mipCount, 128, 128, 255, 0);
            surface1 = allocate(pageSize, mipCount, 10, 10, 10, 0);
        }

        void writeFallback() {
            // Neutral arrays already contain the fallback texel and its replicated surroundings.
        }

        void write(Candidate candidate, List<RtMaterialTextureData.Level> levels) {
            for (int mip = 0; mip < levels.size(); mip++) {
                RtMaterialTextureData.Level level = levels.get(mip);
                int width = Math.max(1, pageSize >> mip);
                int cx = candidate.x >> mip;
                int cy = candidate.y >> mip;
                int gutter = Math.max(1, GUTTER >> mip);
                blit(surface0.get(mip), width, cx, cy, gutter, level.width(), level.height(), level.surface0());
                blit(normalAo.get(mip), width, cx, cy, gutter, level.width(), level.height(), level.normalAo());
                blit(surface1.get(mip), width, cx, cy, gutter, level.width(), level.height(), level.surface1());
            }
        }

        private static List<byte[]> allocate(int size, int mipCount, int r, int g, int b, int a) {
            List<byte[]> result = new ArrayList<>(mipCount);
            int width = size;
            for (int mip = 0; mip < mipCount; mip++) {
                byte[] values = new byte[width * width * 4];
                for (int i = 0; i < values.length; i += 4) {
                    values[i] = (byte) r;
                    values[i + 1] = (byte) g;
                    values[i + 2] = (byte) b;
                    values[i + 3] = (byte) a;
                }
                result.add(values);
                width = Math.max(1, width / 2);
            }
            return result;
        }

        private static void blit(byte[] dst, int dstWidth, int cx, int cy, int gutter,
                                 int srcWidth, int srcHeight, float[] src) {
            for (int dy = -gutter; dy < srcHeight + gutter; dy++) {
                int sy = Math.max(0, Math.min(srcHeight - 1, dy));
                int ty = cy + dy;
                if (ty < 0 || ty >= dstWidth) continue;
                for (int dx = -gutter; dx < srcWidth + gutter; dx++) {
                    int sx = Math.max(0, Math.min(srcWidth - 1, dx));
                    int tx = cx + dx;
                    if (tx < 0 || tx >= dstWidth) continue;
                    int si = (sy * srcWidth + sx) * 4;
                    int di = (ty * dstWidth + tx) * 4;
                    dst[di] = (byte) RtMaterialTextureData.unorm8(src[si]);
                    dst[di + 1] = (byte) RtMaterialTextureData.unorm8(src[si + 1]);
                    dst[di + 2] = (byte) RtMaterialTextureData.unorm8(src[si + 2]);
                    dst[di + 3] = (byte) RtMaterialTextureData.unorm8(src[si + 3]);
                }
            }
        }
    }

    static List<TextureAtlasSprite> blockSprites() {
        TextureAtlas atlas = (TextureAtlas) Minecraft.getInstance().getTextureManager()
                .getTexture(TextureAtlas.LOCATION_BLOCKS);
        List<TextureAtlasSprite> sprites = ((TextureAtlasAccessor) atlas).spectrart$sprites();
        return sprites != null ? sprites : List.of();
    }

    private static Map<Identifier, Integer> discoverEntityMaterialResources(
            List<TextureAtlasSprite> blockSprites, RtMaterialOverrides overrides) {
        Set<Identifier> blockNames = new HashSet<>();
        for (TextureAtlasSprite sprite : blockSprites) {
            if (sprite != null) blockNames.add(sprite.contents().name());
        }
        Map<Identifier, Integer> result = new LinkedHashMap<>();
        Map<Identifier, Resource> authored = Minecraft.getInstance().getResourceManager().listResources(
                "textures", id -> {
                    String p = id.getPath();
                    return p.endsWith("_s.png") || p.endsWith("_n.png") || p.endsWith("_specular.png") || p.endsWith("_normal.png")
                            || p.endsWith("_spec.png") || p.endsWith("_norm.png");
                });
        List<Identifier> ordered = new ArrayList<>(authored.keySet());
        ordered.sort(Comparator.comparing(Identifier::toString));
        for (Identifier material : ordered) {
            String path = material.getPath();
            boolean spec = path.endsWith("_s.png") || path.endsWith("_specular.png") || path.endsWith("_spec.png");
            String albedoPath;
            if (path.endsWith("_s.png") || path.endsWith("_n.png")) {
                albedoPath = path.substring(0, path.length() - 6) + ".png";
            } else if (path.endsWith("_spec.png") || path.endsWith("_norm.png")) {
                albedoPath = path.substring(0, path.length() - 9) + ".png";
            } else if (path.endsWith("_specular.png")) {
                albedoPath = path.substring(0, path.length() - 13) + ".png";
            } else if (path.endsWith("_normal.png")) {
                albedoPath = path.substring(0, path.length() - 11) + ".png";
            } else {
                continue;
            }
            Identifier albedo = Identifier.fromNamespaceAndPath(material.getNamespace(), albedoPath);
            Identifier name = logicalTextureName(albedo);
            if (blockNames.contains(name) || !resourceExists(albedo)) continue;
            result.merge(albedo, spec ? RtMaterialRegistry.FEATURE_SPEC
                    : RtMaterialRegistry.FEATURE_NORMAL, (a, b) -> a | b);
        }
        // Also register any non-block sprite a rule targets, even lacking _s/_n, so overrides
        // (roughness/metalness/model, or an absolute emission.strength_cd_m2 once some other source
        // supplies emission) have a compiled Candidate/Entry to apply to.
        for (RtMaterialOverrides.Rule rule : overrides.rules()) {
            if (rule.block() != null || blockNames.contains(rule.sprite())) {
                continue;
            }
            Identifier albedo = textureLocation(rule.sprite());
            if (resourceExists(albedo)) {
                result.merge(albedo, 0, (a, b) -> a | b);
            }
        }
        return result;
    }

    private static Identifier findSibling(Identifier name, String... suffixes) {
        String path = name.getPath();
        if (path.startsWith("textures/")) {
            path = path.substring("textures/".length());
        }
        for (String suffix : suffixes) {
            Identifier id = Identifier.fromNamespaceAndPath(name.getNamespace(), "textures/" + path + suffix);
            if (resourceExists(id)) {
                return id;
            }
        }
        return null;
    }

    private static Identifier sibling(Identifier name, String suffix) {
        return findSibling(name, suffix);
    }

    private static Identifier textureLocation(Identifier logicalName) {
        return Identifier.fromNamespaceAndPath(logicalName.getNamespace(),
                "textures/" + logicalName.getPath() + ".png");
    }

    /** Strip the {@code textures/} prefix and {@code .png} suffix shared by all material resource paths. */
    static Identifier logicalTextureName(Identifier textureLocation) {
        String path = textureLocation.getPath();
        if (path.startsWith("textures/")) path = path.substring("textures/".length());
        if (path.endsWith(".png")) path = path.substring(0, path.length() - 4);
        return Identifier.fromNamespaceAndPath(textureLocation.getNamespace(), path);
    }

    static int maxLodFor(int width, int height) {
        return Math.min(MAX_VALID_LOD, 31 - Integer.numberOfLeadingZeros(Math.max(width, height)));
    }

    private static Identifier findSiblingTexture(Identifier albedo, String... suffixes) {
        String path = albedo.getPath();
        if (path.endsWith(".png")) path = path.substring(0, path.length() - 4);
        for (String suffix : suffixes) {
            Identifier id = Identifier.fromNamespaceAndPath(albedo.getNamespace(), path + suffix + ".png");
            if (resourceExists(id)) {
                return id;
            }
        }
        return null;
    }

    private static Identifier siblingTexture(Identifier albedo, String suffix) {
        return findSiblingTexture(albedo, suffix);
    }

    private static boolean resourceExists(Identifier location) {
        if (location == null) return false;
        return Minecraft.getInstance().getResourceManager().getResource(location).isPresent();
    }

    private static NativeImage load(Identifier location) throws Exception {
        Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(location);
        if (resource.isEmpty()) return null;
        try (InputStream input = resource.get().open()) {
            return NativeImage.read(input);
        }
    }

    private static int sample(NativeImage image, int x, int y, int width, int height, boolean firstFrameOnly) {
        int sampledHeight = firstFrameOnly ? Math.min(image.getHeight(), image.getWidth()) : image.getHeight();
        int sx = Math.min(image.getWidth() - 1, x * image.getWidth() / width);
        int sy = Math.min(sampledHeight - 1, y * sampledHeight / height);
        return image.getPixel(sx, sy);
    }

    static float inverseExtent(float extent) {
        return Math.abs(extent) > 1.0e-12f ? 1.0f / extent : 0.0f;
    }

    private static int nextPowerOfTwo(int value) {
        if (value <= 1) return 1;
        return 1 << (32 - Integer.numberOfLeadingZeros(value - 1));
    }

    private static int align(int value, int alignment) {
        return (value + alignment - 1) & -alignment;
    }

    // Synchronized: decode failures can now arrive from parallel workers.
    private synchronized void warnOnce(String message, Throwable throwable) {
        if (!loggedFailure) {
            loggedFailure = true;
            SpectraRtMod.LOGGER.warn(message, throwable);
        }
    }
}
