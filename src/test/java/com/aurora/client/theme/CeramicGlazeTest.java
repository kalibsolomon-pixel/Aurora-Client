package com.aurora.client.theme;

import com.aurora.client.SourceTree;
import com.aurora.client.theme.MaterialLighting.Glaze;
import com.aurora.client.theme.MaterialLighting.Profile;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import static org.junit.jupiter.api.Assertions.*;

/** Tiered ceramic glaze (owner, 2026-12-07): satin lip on neutral raised faces, full glaze on emphasis. */
class CeramicGlazeTest {
    private static final int RAISED_TONE = 0xff1d1f27, ACTION = 0xffeb0029;

    private static double glaze(double x, double y, double w, double h, double radius, int scale, Glaze glaze) {
        return MaterialLighting.glazeDelta(x, y, w, h, radius, scale, glaze);
    }

    @Test void noGlazeLeavesEveryExistingBakeUnchanged() {
        for (int y = 0; y < 28; y++) for (int x = 0; x < 120; x++)
            assertEquals(MaterialLighting.face(RAISED_TONE, x, y, 120, 28, 8, 2, 6, 0, Profile.RAISED),
                    MaterialLighting.face(RAISED_TONE, x, y, 120, 28, 8, 2, 6, 0, Profile.RAISED, Glaze.NONE));
        assertEquals(0, glaze(60, 1, 120, 28, 8, 2, Glaze.NONE));
    }

    @Test void lipLightsTheEdgesFacingTheLightOnly() {
        for (int scale = 1; scale <= 4; scale++) {
            double w = 60 * scale, h = 14 * scale, r = 3 * scale;
            double top = glaze(w / 2, .5, w, h, r, scale, Glaze.SATIN);
            double left = glaze(.5, h / 2, w, h, r, scale, Glaze.SATIN);
            assertTrue(top > Glaze.SATIN.lip() * .85, "top lip at scale " + scale);
            assertTrue(left > 0 && left < top, "left lip is weaker than the top at scale " + scale);
            assertEquals(0, glaze(w - .5, h / 2, w, h, r, scale, Glaze.SATIN), "no lip on the right");
            assertEquals(0, glaze(w / 2, h - .5, w, h, r, scale, Glaze.SATIN), "satin has no bounce");
            assertEquals(0, glaze(w / 2, h / 2, w, h, r, scale, Glaze.SATIN), "satin plateau is untouched");
            assertEquals(0, glaze(w / 2, 3 * scale + .5, w, h, r, scale, Glaze.SATIN), "lip stays within two lines");
        }
    }

    @Test void ceramicPoolsSheenTowardTheLightAndSparesCentredLabels() {
        double w = 120, h = 30;
        double upperLeft = glaze(w * .38, 6, w, h, 6, 2, Glaze.CERAMIC);
        double lowerRight = glaze(w * .8, h - 6, w, h, 6, 2, Glaze.CERAMIC);
        double labelCentre = glaze(w / 2, h / 2, w, h, 6, 2, Glaze.CERAMIC);
        // Proportional to the tier, so the shape is tested whatever its strength (faint since 2026-12-11).
        assertTrue(upperLeft > Glaze.CERAMIC.sheen() / 2, "sheen pools at the upper left: " + upperLeft);
        assertEquals(0, lowerRight, "no sheen at the lower right");
        assertTrue(labelCentre < Glaze.CERAMIC.sheen() * .19, "centred label keeps its contrast: " + labelCentre);
        assertTrue(glaze(w / 2, h - .5, w, h, 6, 2, Glaze.CERAMIC) > Glaze.CERAMIC.bounce() / 2, "bounce on the bottom edge");
    }

    @Test void bakeMatchesThePerPixelReferenceForEveryGlazeTier() {
        int[][] shapes = {{120, 28, 8, 2}, {28, 28, 14, 2}, {90, 42, 0, 3}, {33, 15, 4, 1}, {200, 60, 12, 4}};
        for (Glaze glaze : new Glaze[]{Glaze.NONE, Glaze.SATIN, Glaze.CERAMIC})
            for (Profile profile : new Profile[]{Profile.RAISED, Profile.DOME, Profile.PRESSED})
                for (int[] s : shapes)
                    for (int color : new int[]{RAISED_TONE, ACTION}) {
                        var bake = new MaterialLighting.FaceBake(s[0], s[1], s[2], s[3], 6, -4, profile, glaze);
                        for (int y = 0; y < s[1]; y++) for (int x = 0; x < s[0]; x++)
                            assertEquals(MaterialLighting.face(color, x, y, s[0], s[1], s[2], s[3], 6, -4, profile, glaze),
                                    bake.shade(color, x, y), glaze + " " + profile + " " + x + "," + y);
                    }
    }

    @Test void emphasisFacesAreGlazedAndNeutralRaisedFacesSatin() throws Exception {
        String material = Files.readString(SourceTree.resolve(SourceTree.ADAPTER
                + "/src/client/java/com/aurora/client/ui/component/MaterialSurface.java"));
        assertTrue(material.contains("case PRIMARY,PRIMARY_LIGHT,MODULE_ON,MODULE_ON_HOVER,KNOB -> Glaze.CERAMIC;"));
        assertTrue(material.contains("case RAISED,HOVER,OVERLAY -> Glaze.SATIN;"));
        assertTrue(material.contains("default -> Glaze.NONE;"), "pressed, inset and flat faces carry no glaze");
        assertTrue(material.contains("light.top,light.bottom,light.profile,light.glaze()"),
                "the glaze is baked into the cached template, never drawn per frame");
    }
}
