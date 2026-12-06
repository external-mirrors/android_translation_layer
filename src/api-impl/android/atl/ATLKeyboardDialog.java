package android.atl;

import android.app.Dialog;
import android.atl.annotation.p;
import android.content.Context;

public class ATLKeyboardDialog extends Dialog {
	@Override
	protected native @p("GtkWindow *") long nativeInit(@p("GtkWidget *") long decor_view);

	public ATLKeyboardDialog(Context context) {
		super(context);
	}
}
