package android.widget;

import android.atl.annotation.p;
import android.content.Context;
import android.util.AttributeSet;

public class ImageButton extends ImageView {

	public ImageButton(Context context) {
		this(context, null);
	}

	public ImageButton(Context context, AttributeSet attributeSet) {
		super(context, attributeSet, com.android.internal.R.attr.imageButtonStyle);
	}

	public ImageButton(Context context, AttributeSet attributeSet, int defStyleAttr) {
		super(context, attributeSet, defStyleAttr);
	}

	@Override
	protected native @p("GtkWidget *") long native_constructor(Context context, AttributeSet attrs);
	@Override
	protected native void native_setDrawable(@p("GtkWidget *") long widget, long paintable);
	@Override
	protected native void nativeSetOnClickListener(@p("GtkWidget *") long widget);
	@Override
	protected void native_setScaleType(@p("GtkWidget *") long widget, int scale_type) {}
}
