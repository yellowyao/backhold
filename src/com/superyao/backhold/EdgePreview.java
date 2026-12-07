package com.superyao.backhold;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PointF;
import android.graphics.drawable.Drawable;
import android.view.View;

/** 临时借用当前侧边气泡的原生图标位置，结束时交还给 SystemUI。 */
final class EdgePreview {
    private static final ColorOs.Call ICON_SIZE = new ColorOs.Call("getIconSize");
    private static final ColorOs.Call BEZIER = new ColorOs.Call("getBezierCalculator");
    private static final ColorOs.Call SET_ICON = new ColorOs.Call("setBackIcon", Bitmap.class);
    private static final ColorOs.Call MOVE_TIP = new ColorOs.Call("onTouchEvent", PointF.class);
    private final View view;
    private final Bitmap arrow;
    private final Bitmap appIcon;
    private final Object bezier;
    private final PointF tip = new PointF();

    private EdgePreview(View view, Bitmap arrow, Bitmap appIcon, Object bezier) {
        this.view = view;
        this.arrow = arrow;
        this.appIcon = appIcon;
        this.bezier = bezier;
    }

    static EdgePreview show(Object detector, boolean left, Drawable icon) {
        Object manager = ColorOs.field(detector, "mSideGestureViewManager");
        if (manager == null) return null;
        View view = (View) ColorOs.field(manager, left ? "navLeftView" : "navRightView");
        if (view == null || !view.isShown()) return null;
        Object configuration = ColorOs.field(view, "sideGestureConfiguration");
        int size = (int) ICON_SIZE.on(configuration);
        Bitmap arrow = (Bitmap) ColorOs.field(view, "backIcon");
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Object bezier = BEZIER.on(view);
        // 右侧的原生箭头矩阵旋转了 180°。预先抵消旋转，应用图标在两侧都保持正立。
        if ((int) ColorOs.field(bezier, "layoutDirection") == 1) canvas.rotate(180f, size / 2f, size / 2f);
        icon.setBounds(0, 0, size, size);
        icon.draw(canvas);
        SET_ICON.on(view, bitmap);
        view.invalidate();
        return new EdgePreview(view, arrow, bitmap, bezier);
    }

    void expandTo(float x, float y) {
        // 只展开气泡的绘制位置。取消和松手仍使用原始触点。
        tip.set(x, y);
        MOVE_TIP.on(bezier, tip);
    }

    void close() {
        if (ColorOs.field(view, "backIcon") == appIcon) {
            SET_ICON.on(view, arrow);
            view.invalidate();
        }
    }
}
