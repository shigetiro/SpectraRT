package dev.comfyfluffy.spectrart.rt.pipeline;

import dev.comfyfluffy.spectrart.SpectraRtConfig;
import dev.comfyfluffy.spectrart.client.VanillaRenderController;
import dev.comfyfluffy.spectrart.rt.RtComposite;
import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RtRasterMotionTest {

    @Test
    void testProjectionAndUnprojection() {
        float fov = (float) Math.toRadians(70);
        float aspect = 1920f / 1080f;
        float zNear = 0.05f;
        float zFar = 1000f;

        Matrix4f proj = new Matrix4f().setPerspective(fov, aspect, zFar, zNear, true);
        Matrix4f view = new Matrix4f().identity(); // camera at origin, looking down -Z

        Matrix4f viewProj = new Matrix4f(proj).mul(view);
        Matrix4f invViewProj = new Matrix4f(viewProj).invert();

        // Top of screen pixel: pix.y = 100 out of 1080 (near top)
        float uvY = 100f / 1080f; // approx 0.0925 (top of screen)
        float wrongNdcY = uvY * 2.0f - 1.0f; // approx -0.8148 (NEGATIVE!)

        Vector4f unprojectWrong = new Vector4f(0f, wrongNdcY, 0.01f, 1.0f);
        invViewProj.transform(unprojectWrong);
        float unprojectedYWrong = unprojectWrong.y / unprojectWrong.w;

        // Correct NDC Y:
        float flippedNdcY = 1.0f - uvY * 2.0f;
        Vector4f unprojectFlipped = new Vector4f(0f, flippedNdcY, 0.01f, 1.0f);
        invViewProj.transform(unprojectFlipped);
        float unprojectedYFlipped = unprojectFlipped.y / unprojectFlipped.w;

        assertTrue(unprojectedYFlipped > 0, "Top of screen should have positive Y (above camera)");
        assertTrue(unprojectedYWrong < 0, "Wrong NDC formula gives negative Y (pointing down into the ground)");
    }

    @Test
    void testMotionVectorsCameraTranslation() {
        float fov = (float) Math.toRadians(70);
        float aspect = 1920f / 1080f;
        float zNear = 0.05f;
        float zFar = 1000f;
        Vector2f renderSize = new Vector2f(1920f, 1080f);

        Matrix4f proj = new Matrix4f().setPerspective(fov, aspect, zFar, zNear, true);
        Matrix4f invViewProj = new Matrix4f(proj).invert();

        // Object in front of camera at (0, 0, -10)
        // Projected to screen center: uv = (0.5, 0.5)
        Vector2f uv = new Vector2f(0.5f, 0.5f);
        Vector2f ndc = new Vector2f(uv.x * 2.0f - 1.0f, 1.0f - uv.y * 2.0f); // (0, 0)

        // Depth at z = -10
        Vector4f clip = new Vector4f(0f, 0f, -10f, 1f);
        proj.transform(clip);
        float depth = clip.z / clip.w;

        // Unproject depth
        Vector4f worldPosH = new Vector4f(ndc.x, ndc.y, depth, 1f);
        invViewProj.transform(worldPosH);
        Vector3f hitCamRel = new Vector3f(worldPosH.x / worldPosH.w, worldPosH.y / worldPosH.w, worldPosH.z / worldPosH.w);

        assertEquals(0f, hitCamRel.x, 1e-4f);
        assertEquals(0f, hitCamRel.y, 1e-4f);
        assertEquals(-10f, hitCamRel.z, 1e-4f);

        // Case 1: Camera static
        Vector3f camDeltaStatic = new Vector3f(0f, 0f, 0f);
        Vector4f prevClipStatic = new Vector4f(hitCamRel.x + camDeltaStatic.x, hitCamRel.y + camDeltaStatic.y, hitCamRel.z + camDeltaStatic.z, 1f);
        proj.transform(prevClipStatic);
        Vector2f prevNdcStatic = new Vector2f(prevClipStatic.x / prevClipStatic.w, prevClipStatic.y / prevClipStatic.w);
        Vector2f mvStatic = new Vector2f(
                (prevNdcStatic.x - ndc.x) * 0.5f * renderSize.x,
                (ndc.y - prevNdcStatic.y) * 0.5f * renderSize.y
        );
        assertEquals(0f, mvStatic.x, 1e-4f, "Static camera must have zero motion in X");
        assertEquals(0f, mvStatic.y, 1e-4f, "Static camera must have zero motion in Y");

        // Case 2: Camera moved DOWN by 1 block (camDelta = (0, -1, 0))
        Vector3f camDeltaDown = new Vector3f(0f, -1f, 0f);
        Vector4f prevClipDown = new Vector4f(hitCamRel.x + camDeltaDown.x, hitCamRel.y + camDeltaDown.y, hitCamRel.z + camDeltaDown.z, 1f);
        proj.transform(prevClipDown);
        Vector2f prevNdcDown = new Vector2f(prevClipDown.x / prevClipDown.w, prevClipDown.y / prevClipDown.w);
        Vector2f mvDown = new Vector2f(
                (prevNdcDown.x - ndc.x) * 0.5f * renderSize.x,
                (ndc.y - prevNdcDown.y) * 0.5f * renderSize.y
        );
        assertTrue(mvDown.y > 0, "Moving camera DOWN means previous position was lower on screen (+Y in pixels)");

        // Case 3: Camera moved RIGHT by 1 block (camDelta = (1, 0, 0))
        Vector3f camDeltaRight = new Vector3f(1f, 0f, 0f);
        Vector4f prevClipRight = new Vector4f(hitCamRel.x + camDeltaRight.x, hitCamRel.y + camDeltaRight.y, hitCamRel.z + camDeltaRight.z, 1f);
        proj.transform(prevClipRight);
        Vector2f prevNdcRight = new Vector2f(prevClipRight.x / prevClipRight.w, prevClipRight.y / prevClipRight.w);
        Vector2f mvRight = new Vector2f(
                (prevNdcRight.x - ndc.x) * 0.5f * renderSize.x,
                (ndc.y - prevNdcRight.y) * 0.5f * renderSize.y
        );
        assertTrue(mvRight.x > 0, "Moving camera RIGHT means previous position was to the right (+X in pixels)");
    }

    @Test
    void testRasterModeConfigurationSwitches() {
        // When RENDER_TIER is VANILLA_RASTER, isRasterMode() must always be true
        SpectraRtConfig.Rt.ENABLED.set(true);
        SpectraRtConfig.Rt.RENDER_TIER.set(SpectraRtConfig.RenderTier.VANILLA_RASTER);
        assertTrue(RtComposite.isRasterMode());
        assertFalse(RtComposite.enabled());
        assertTrue(VanillaRenderController.rtRuntimeWorkRequested());

        // When RT is ENABLED = false and DLSS is AUTO (active), isRasterMode() must be true
        SpectraRtConfig.Rt.ENABLED.set(false);
        SpectraRtConfig.Rt.RENDER_TIER.set(SpectraRtConfig.RenderTier.FULL_PATH_TRACING);
        SpectraRtConfig.Rt.Upscale.MODE.set(SpectraRtConfig.UpscalerMode.AUTO);
        assertTrue(RtComposite.isRasterMode());
        assertFalse(RtComposite.enabled());
        assertTrue(VanillaRenderController.rtRuntimeWorkRequested());

        // When RT is ENABLED = false and DLSS is OFF, FG is OFF, Debug is 0: isRasterMode() must be false
        SpectraRtConfig.Rt.Upscale.MODE.set(SpectraRtConfig.UpscalerMode.OFF);
        SpectraRtConfig.Rt.Fg.MODE.set(SpectraRtConfig.FrameGenerator.OFF);
        SpectraRtConfig.Rt.Composite.DEBUG_VIEW.set(0);
        assertFalse(RtComposite.isRasterMode());
        assertFalse(VanillaRenderController.rtRuntimeWorkRequested());
    }
}
