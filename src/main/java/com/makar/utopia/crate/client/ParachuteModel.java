package com.makar.utopia.crate.client;

import com.makar.utopia.Utopia;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

final class ParachuteModel {
    static final ResourceLocation TEXTURE =
            ResourceLocation.fromNamespaceAndPath(Utopia.MOD_ID, "textures/entity/parachute.png");

    private static final int SECTORS = 16;
    private static final int CORD_COLOR = 0x424439;
    private static final int[] PANEL_COLORS = {
            0xb46a43, 0xc28253, 0xc9b38a, 0xbda57c,
            0xb46a43, 0xc28253, 0xc9b38a, 0xbda57c
    };
    private static final Ring[] RINGS = {
            new Ring(1.23, 2.29, 0.04),
            new Ring(1.26, 2.36, 0.04),
            new Ring(1.12, 2.64, 0.03),
            new Ring(0.80, 2.93, 0.02),
            new Ring(0.44, 3.12, 0.01),
            new Ring(0.12, 3.17, 0.00)
    };
    private static final List<Quad> CLOTH = buildCloth(PANEL_COLORS, 0x665746);
    private static final List<Quad> LIMITED_CLOTH = buildCloth(new int[]{
            0x2676db, 0xf3faff, 0x2676db, 0xf3faff, 0x2676db, 0xf3faff, 0x2676db, 0xf3faff
    }, 0x173b6c);

    private ParachuteModel() {
    }

    static void render(PoseStack.Pose pose, MultiBufferSource buffers, int light, float age, boolean limited) {
        var vertices = buffers.getBuffer(RenderType.entityCutout(TEXTURE));
        var sway = new Vec3(Math.sin(age * 0.085) * 0.08, 0, Math.sin(age * 0.063) * 0.06);
        for (Quad quad : limited ? LIMITED_CLOTH : CLOTH) {
            drawBothSides(vertices, pose, light, quad, sway);
        }

        for (int corner = 0; corner < 4; corner++) {
            int sector = 2 + corner * 4;
            Vec3 edge = point(RINGS[0], sector).add(sway);
            Vec3 anchor = new Vec3(Math.copySign(0.35, edge.x), 0.81, Math.copySign(0.35, edge.z));
            Vec3 junction = anchor.lerp(edge, 0.33);
            cord(vertices, pose, light, anchor, junction, 0.012);
            cord(vertices, pose, light, junction, edge, 0.008);
            cord(vertices, pose, light, junction, point(RINGS[0], sector - 2).add(sway), 0.008);
            cord(vertices, pose, light, junction, point(RINGS[0], sector + 2).add(sway), 0.008);
        }
    }

    private static List<Quad> buildCloth(int[] panels, int trim) {
        List<Quad> quads = new ArrayList<>();
        for (int sector = 0; sector < SECTORS; sector++) {
            int color = panels[sector / 2];
            for (int band = 0; band < RINGS.length - 1; band++) {
                var bottom = RINGS[band];
                var top = RINGS[band + 1];
                int bandColor = band == 0 ? trim : color;
                quads.add(new Quad(point(bottom, sector), point(top, sector),
                        point(top, sector + 1), point(bottom, sector + 1), bandColor));
            }
        }
        return List.copyOf(quads);
    }

    private static Vec3 point(Ring ring, int sector) {
        double angle = Math.PI * 2 * sector / SECTORS;
        boolean panelCenter = (sector & 1) != 0;
        double radius = ring.radius + (panelCenter ? ring.scallop : 0.0);
        double height = ring.height + (panelCenter ? ring.scallop : 0.0);
        return new Vec3(Math.cos(angle) * radius, height, Math.sin(angle) * radius * 0.82);
    }

    private static void cord(VertexConsumer vertices, PoseStack.Pose pose, int light,
                             Vec3 start, Vec3 end, double width) {
        Vec3 along = end.subtract(start).normalize();
        Vec3 across = along.cross(new Vec3(1, 0, 0)).normalize().scale(width);
        Vec3 depth = along.cross(across).normalize().scale(width);
        drawBothSides(vertices, pose, light,
                new Quad(start.subtract(across), end.subtract(across), end.add(across), start.add(across), CORD_COLOR),
                Vec3.ZERO);
        drawBothSides(vertices, pose, light,
                new Quad(start.subtract(depth), end.subtract(depth), end.add(depth), start.add(depth), CORD_COLOR),
                Vec3.ZERO);
    }

    private static void drawBothSides(VertexConsumer vertices, PoseStack.Pose pose, int light, Quad quad, Vec3 shift) {
        Vec3 normal = quad.b.subtract(quad.a).cross(quad.c.subtract(quad.a)).normalize();
        vertex(vertices, pose, light, quad.color, quad.a.add(shift), normal);
        vertex(vertices, pose, light, quad.color, quad.b.add(shift), normal);
        vertex(vertices, pose, light, quad.color, quad.c.add(shift), normal);
        vertex(vertices, pose, light, quad.color, quad.d.add(shift), normal);

        Vec3 back = normal.reverse();
        vertex(vertices, pose, light, quad.color, quad.d.add(shift), back);
        vertex(vertices, pose, light, quad.color, quad.c.add(shift), back);
        vertex(vertices, pose, light, quad.color, quad.b.add(shift), back);
        vertex(vertices, pose, light, quad.color, quad.a.add(shift), back);
    }

    private static void vertex(VertexConsumer vertices, PoseStack.Pose pose, int light,
                               int color, Vec3 position, Vec3 normal) {
        vertices.vertex(pose.pose(), (float) position.x, (float) position.y, (float) position.z)
                .color((color >> 16) & 255, (color >> 8) & 255, color & 255, 255)
                .uv(0.5f, 0.5f)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(pose.normal(), (float) normal.x, (float) normal.y, (float) normal.z)
                .endVertex();
    }

    private record Ring(double radius, double height, double scallop) {
    }

    private record Quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color) {
    }
}
