package com.makar.utopia.client;

import org.joml.Matrix4f;

public final class MarkerProjectionProbe {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }
    public static void main(String[] args) {
        var view=new Matrix4f().perspective((float)Math.toRadians(90),1,0.05f,64);
        var far=MarkerProjection.project(view,0,84,-1024,0.5,84.5,0.5);
        check(far!=null && far.u()==0.5f && far.v()==0.5f && far.distance()==1024);
        var higher=MarkerProjection.project(view,0,84,-1024,0.5,128.5,0.5);
        check(higher!=null && higher.v()>far.v());
        var right=MarkerProjection.project(view,0,84,-1024,12.5,84.5,0.5);
        check(right!=null && right.u()<far.u());
        check(MarkerProjection.project(view,0,84,12,0.5,84.5,0.5)==null);
        check(Math.abs(MarkerProjection.MENU_SCALE*MarkerProjection.MENU_SCALE-0.2)<0.00001);
    }
}
