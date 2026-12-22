package com.makar.utopia.client;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import org.joml.Matrix4f;
import org.lwjgl.glfw.GLFW;

/** Input and lifetime for the map drawn on the tablet's physical display. */
final class TabletPrototypeScreen extends Screen {
    private final TabletMapView map;
    private TabletDisplayProjection displayProjection;
    private int displayHeight;
    private boolean draggingMap;
    private boolean movedDrag;
    private TabletDisplayProjection.Point dragPoint;

    TabletPrototypeScreen(ResourceKey<Level> dimension) {
        super(Component.translatable("tablet.utopia.map"));
        map = new TabletMapView(Level.OVERWORLD.equals(dimension));
    }

    TabletMapView map() { return map; }

    void captureDisplay(Matrix4f pose, TabletPrototypeModel.DisplaySurface display) {
        displayProjection = new TabletDisplayProjection(pose, display, minecraft.getWindow());
        displayHeight = TabletMapView.height(display);
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        if (minecraft.getConnection()!=null) { PeoplePanel.retryRoster(); map.panel.marketTick(); }
        if (minecraft.player != null && minecraft.level != null) map.tick(minecraft.level, minecraft.player);
    }

    @Override public void onClose() { TabletPrototypeClient.close(); }

    @Override
    public void removed() {
        if (minecraft.player!=null && minecraft.getConnection()!=null)
            PeoplePanel.unsubscribe();
        PeoplePanel.closeRoster();
        map.close();
        TabletDisplayTarget.release();
        TabletPrototypeClient.resetState();
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE && map.clock.close()) return true;
        if (map.markers.open() && key!=GLFW.GLFW_KEY_TAB) { map.markers.key(key); return true; }
        if (map.people.shown && map.people.key(key)) return true;
        if (key==GLFW.GLFW_KEY_ESCAPE) onClose();
        if (key==GLFW.GLFW_KEY_TAB) TabletPrototypeClient.pressUse();
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scan, int modifiers) {
        if (key==GLFW.GLFW_KEY_TAB) TabletPrototypeClient.releaseUse();
        return true;
    }

    @Override
    public boolean charTyped(char c,int modifiers) {
        if (map.markers.open()) map.markers.type(c);
        else if (map.people.shown) map.people.type(c);
        return true;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        var point = pick(x, y);
        if (map.clockVisible() && map.clock.captures(point, displayHeight)) {
            draggingMap = false;
            dragPoint = null;
            if (point != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) map.clock.click(point, displayHeight);
            return true;
        }
        if (button==GLFW.GLFW_MOUSE_BUTTON_RIGHT && map.panel.isMap() && !map.people.shown
                && TabletMapView.overMap(point,displayHeight) && point.y()<displayHeight-20) {
            draggingMap=false;
            map.markerMenu(point,displayHeight);
            return true;
        }
        if (map.markers.open()) {
            if (point!=null && button==GLFW.GLFW_MOUSE_BUTTON_LEFT) map.markers.click((int)point.x(),(int)point.y());
            else map.markers.close();
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && point != null) {
            if (!map.people.shown && map.panel.isMap() && point.x()>=316 && point.x()<380
                    && point.y()>=displayHeight-41 && point.y()<displayHeight-23) {
                map.people.toggle();
                return true;
            }
            if (map.people.shown) { map.people.click((int)point.x(),(int)point.y(),displayHeight); return true; }
            if (map.panel.tabletClick((int)point.x(),(int)point.y(),displayHeight,map)) return true;
            if (TabletMapView.overRecenter(point)) {
                map.recenter();
                return true;
            }
            if (TabletMapView.overMap(point, displayHeight)) {
                draggingMap = true;
                movedDrag = false;
                dragPoint = point;
                return true;
            }
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT || !draggingMap) return false;
        var point = pick(x, y);
        if (!TabletMapView.overMap(point, displayHeight)) {
            dragPoint = null;
            movedDrag = true;
        } else if (dragPoint == null) {
            dragPoint = point;
        } else {
            double deltaX = point.x() - dragPoint.x();
            double deltaY = point.y() - dragPoint.y();
            if (movedDrag || Math.hypot(deltaX, deltaY) >= 1.5) {
                map.pan(deltaX, deltaY, displayHeight);
                movedDrag = true;
                dragPoint = point;
            }
        }
        return true;
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && draggingMap) {
            draggingMap = false;
            dragPoint = null;
        }
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double delta) {
        var point = pick(x, y);
        if (map.clockVisible() && map.clock.captures(point, displayHeight)) return true;
        if (map.markers.open()) return true;
        if (map.people.shown) { map.people.scroll(delta); return true; }
        if (point != null && !map.panel.isMap()) {
            map.panel.scroll(point.x()-5,delta);
            return true;
        }
        if (!TabletMapView.overMap(point, displayHeight)) return false;
        map.zoom(point, displayHeight, delta);
        return true;
    }

    private TabletDisplayProjection.Point pick(double x, double y) {
        return TabletPrototypeClient.isOpen() && displayProjection != null
                ? displayProjection.pick(x, y, minecraft.getWindow()) : null;
    }

    TabletDisplayProjection.Point mapPointer() {
        var window = minecraft.getWindow();
        return pick(minecraft.mouseHandler.xpos() * window.getGuiScaledWidth() / window.getScreenWidth(),
                minecraft.mouseHandler.ypos() * window.getGuiScaledHeight() / window.getScreenHeight());
    }
}
