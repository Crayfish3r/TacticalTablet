package com.makar.utopia.shop.client;

import com.google.gson.Gson;
import com.makar.utopia.Utopia;
import com.makar.utopia.shop.SafeBlock;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.WeakHashMap;

/** Renders the authored meshes and cubes, not a cube-only approximation. No server tick. */
@Mod.EventBusSubscriber(modid=Utopia.MOD_ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class SafeRenderer implements BlockEntityRenderer<SafeBlock.Marker> {
    private static final ResourceLocation GEOMETRY=new ResourceLocation(Utopia.MOD_ID,"models/block/player_safe_mesh.json");
    private static final ResourceLocation TEXTURE=new ResourceLocation(Utopia.MOD_ID,"textures/block/player_safe.png");
    private record Model(float[] pivot,float closed,float open,int durationTicks,float scale,float[][][] body,float[][][] door) {}
    private record Motion(float from,float to,double began) {
        float value(double now,int ticks) { float t=Mth.clamp((float)((now-began)/ticks),0,1); return Mth.lerp(t*t*(3-2*t),from,to); }
    }
    private final Model model;
    private final WeakHashMap<SafeBlock.Marker,Motion> motion=new WeakHashMap<>();
    public SafeRenderer(BlockEntityRendererProvider.Context context) {
        try(var in=new InputStreamReader(Minecraft.getInstance().getResourceManager().open(GEOMETRY),StandardCharsets.UTF_8)) {
            model=new Gson().fromJson(in,Model.class);
        } catch(Exception ex) { throw new IllegalStateException("Cannot load Utopia safe geometry",ex); }
    }
    @SubscribeEvent public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(Utopia.SAFE_MARKER.get(),SafeRenderer::new);
    }
    @Override public void render(SafeBlock.Marker safe,float partialTick,PoseStack pose,MultiBufferSource buffers,int light,int overlay) {
        if(safe.getLevel()==null || !safe.getBlockState().hasProperty(SafeBlock.OPEN)
                || safe.getBlockState().getValue(SafeBlock.UPPER)) return;
        float target=safe.getBlockState().getValue(SafeBlock.OPEN)?model.open:model.closed;
        double now=safe.getLevel().getGameTime()+partialTick;
        Motion m=motion.get(safe);
        if(m==null) { m=new Motion(target,target,now); motion.put(safe,m); }
        else if(m.to!=target) { m=new Motion(m.value(now,model.durationTicks),target,now); motion.put(safe,m); }
        float angle=m.value(now,model.durationTicks);
        var vertex=buffers.getBuffer(RenderType.entityCutoutNoCull(TEXTURE));
        pose.pushPose(); pose.translate(.5,0,.5);
        float yaw=switch(safe.getBlockState().getValue(SafeBlock.FACING)) { case EAST -> -90; case SOUTH -> 180; case WEST -> 90; default -> 0; };
        pose.mulPose(Axis.YP.rotationDegrees(yaw));
        // Existing v1 safes blocked by an overhead world block stay at the old size until moved.
        float scale=SafeBlock.hasUpper(safe.getLevel(),safe.getBlockPos())?model.scale:model.scale/1.5f;
        pose.scale(scale,scale,scale);
        draw(model.body,pose.last(),vertex,light,overlay);
        pose.translate(model.pivot[0],model.pivot[1],model.pivot[2]); pose.mulPose(Axis.YP.rotationDegrees(angle));
        pose.translate(-model.pivot[0],-model.pivot[1],-model.pivot[2]);
        draw(model.door,pose.last(),vertex,light,overlay); pose.popPose();
    }
    private static void draw(float[][][] faces,PoseStack.Pose pose,VertexConsumer out,int light,int overlay) {
        for(var f:faces) {
            float ax=f[1][0]-f[0][0], ay=f[1][1]-f[0][1], az=f[1][2]-f[0][2];
            float bx=f[2][0]-f[0][0], by=f[2][1]-f[0][1], bz=f[2][2]-f[0][2];
            float nx=ay*bz-az*by, ny=az*bx-ax*bz, nz=ax*by-ay*bx;
            float length=Mth.sqrt(nx*nx+ny*ny+nz*nz); if(length<.000001f) continue;
            nx/=length; ny/=length; nz/=length;
            for(var p:f) out.vertex(pose.pose(),p[0],p[1],p[2]).color(255,255,255,255).uv(p[3],p[4])
                    .overlayCoords(overlay).uv2(light).normal(pose.normal(),nx,ny,nz).endVertex();
        }
    }
}
