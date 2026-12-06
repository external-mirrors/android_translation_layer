package android.widget;

import android.atl.annotation.Export;
import android.atl.annotation.p;
import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Gravity;
import android.view.View;

public class PopupWindow {

	int input_method_mode = 0;

	public PopupWindow(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
		popover = native_constructor();
	}

	public PopupWindow(Context context) {
		this(context, null, 0, 0);
	}

	public PopupWindow() {
		popover = native_constructor();
	}

	public PopupWindow(View contentView, int width, int height, boolean focusable) {
		popover = native_constructor();
		setContentView(contentView);
		setWidth(width);
		setHeight(height);
		setFocusable(focusable);
	}

	public PopupWindow(View contentView, int width, int height) {
		this(contentView, width, height, true);
	}

	private View contentView;
	private Drawable background;
	private @p("GtkWidget *") long popover; // native pointer to GtkPopover
	private boolean focusable;
	private boolean touchModal;
	private OnDismissListener onDismissListener;

	public interface OnDismissListener {
		@Export
		public void onDismiss();
	}

	public void setBackgroundDrawable(Drawable background) {
		this.background = background;
		/* FIXME: use a decorview? */
		if (contentView != null) {
			contentView.setBackgroundDrawable(background);
		}
	}

	public void setInputMethodMode(int mode) {
		input_method_mode = mode;
	}

	public int getInputMethodMode() {
		return input_method_mode;
	}

	public boolean isShowing() {
		return native_isShowing(popover);
	}

	public void setFocusable(boolean focusable) {
		this.focusable = focusable;
		setTouchModal(focusable || touchModal);
	}

	public Drawable getBackground() {
		return background;
	}

	public void setContentView(View view) {
		contentView = view;
		if (contentView != null) {
			contentView.setBackground(getBackground());
		}
		native_setContentView(popover, view == null ? 0 : view.widget);
	}

	public int getMaxAvailableHeight(View anchor, int yOffset) { return 500; }

	public int getMaxAvailableHeight(View anchor, int yOffset, boolean ignoreKeyboard) { return 500; }

	public void setOutsideTouchable(boolean touchable) {
		native_setOutsideTouchable(popover, touchable);
	}

	public void setTouchInterceptor(View.OnTouchListener listener) {}

	public void showAsDropDown(View anchor, int xoff, int yoff, int gravity) {
		native_showAsDropDown(popover, anchor.widget, xoff, yoff, gravity);
	}

	public View getContentView() {
		return contentView;
	}

	public void setTouchable(boolean touchable) {
		native_setTouchable(popover, touchable);
	}

	public void showAsDropDown(View anchor, int xoff, int yoff) {
		if (!anchor.isAttachedToWindow()) {
			Log.e("PopupWindow", "anchor is not attached to window");
			return;
		}
		native_showAsDropDown(popover, anchor.widget, xoff, yoff, Gravity.NO_GRAVITY);
	}

	public void showAsDropDown(View anchor) {
		showAsDropDown(anchor, 0, 0);
	}

	public void showAtLocation(View parent, int gravity, int x, int y) {
		native_showAsDropDown(popover, parent.widget, x, y, gravity);
	}

	public void dismiss() {
		native_dismiss(popover);
	}

	public void setAnimationStyle(int animationStyle) {}

	public void setTouchModal(boolean touchModal) {
		this.touchModal = touchModal;
		native_setTouchModal(popover, focusable || touchModal);
	}

	public void setElevation(float elevation) {}

	public void update(View anchor, int xoff, int yoff, int width, int height) {
		native_update(popover, anchor.widget, xoff, yoff, width, height);
	}

	public void setWindowLayoutType(int type) {}

	public void setIsClippedToScreen(boolean isClippedToScreen) {}

	public void setEpicenterBounds(Rect bounds) {}

	public void setClippingEnabled(boolean enabled) {}

	/* TODO: handle LayoutParams.WRAP_CONTENT and LayoutParams.MATCH_PARENT */
	public void setWidth(int width) {
		if (width < 0)
			return;

		native_setWidth(popover, width);
	}

	public void setHeight(int height) {
		if (height < 0)
			return;

		native_setHeight(popover, height);
	}

	public int getWidth() {
		return native_getWidth(popover);
	}

	public int getHeight() {
		return native_getHeight(popover);
	}

	public void update(int x, int y, int width, int height) {}

	public void setWindowLayoutMode(int widthSpec, int heightSpec) {}

	public boolean isTouchable() {
		return native_isTouchable(popover);
	}

	public void setOverlapAnchor(boolean overlap) {
	}

	public void setSoftInputMode(int mode) {}

	public void setOnDismissListener(OnDismissListener listener) {
		onDismissListener = listener;
	}

	@Export
	private void performDismiss() {
		if (onDismissListener != null)
			onDismissListener.onDismiss();
	}

	@Override
	protected void finalize() throws Throwable {
		try {
			native_destructor(popover);
		} finally {
			super.finalize();
		}
	}

	protected native @p("GtkWidget *") long native_constructor();
	protected native void native_setContentView(@p("GtkWidget *") long widget, @p("GtkWidget *") long contentView);
	protected native void native_showAsDropDown(@p("GtkWidget *") long widget, @p("GtkWidget *") long anchor, int xoff, int yoff, int gravity);
	protected native boolean native_isShowing(@p("GtkWidget *") long widget);
	protected native void native_setTouchable(@p("GtkWidget *") long widget, boolean touchable);
	protected native void native_setTouchModal(@p("GtkWidget *") long widget, boolean touchable);
	protected native void native_setOutsideTouchable(@p("GtkWidget *") long widget, boolean touchable);
	protected native void native_dismiss(@p("GtkWidget *") long widget);
	protected native void native_update(@p("GtkWidget *") long widget, @p("GtkWidget *") long anchor, int xoff, int yoff, int width, int height);
	public native void native_setWidth(@p("GtkWidget *") long widget, int width);
	public native void native_setHeight(@p("GtkWidget *") long widget, int height);
	public native int native_getWidth(@p("GtkWidget *") long widget);
	public native int native_getHeight(@p("GtkWidget *") long widget);
	public native boolean native_isTouchable(@p("GtkWidget *") long widget);
	protected native void native_destructor(@p("GtkWidget *") long widget);

}
