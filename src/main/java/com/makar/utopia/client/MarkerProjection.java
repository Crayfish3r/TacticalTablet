package com.makar.utopia.client;

import org.joml.Matrix4fc;
import org.joml.Vector4f;

/** Project a fixed block centre. The camera can move in all three axes. */
final class MarkerProjection {
    static final float MENU_SCALE=0.4472136f; // area ratio 1/5
    record Point(float u,float v,int distance) {}
    private MarkerProjection() {}

    static Point project(Matrix4fc viewProjection,int x,int y,int z,double eyeX,double eyeY,double eyeZ) {
        double dx=x+0.5-eyeX,dy=y+0.5-eyeY,dz=z+0.5-eyeZ;
        var clip=new Vector4f((float)dx,(float)dy,(float)dz,1).mul(viewProjection);
        if (clip.w<=0.01f || Math.abs(clip.x)>clip.w || Math.abs(clip.y)>clip.w) return null;
        int distance=(int)Math.round(Math.sqrt(dx*dx+dy*dy+dz*dz));
        return new Point(0.5f+0.5f*clip.x/clip.w,0.5f-0.5f*clip.y/clip.w,distance);
    }
}
