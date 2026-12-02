#include <gtk/gtk.h>

#include "../util.h"
#include "WrapperWidget.h"

#include "generated_headers/android_widget_RadioButton.h"
#include "jni.h"

static void on_checked_state_changed(GObject *self, GParamSpec *pspec, WrapperWidget *wrapper)
{
	J__View__refreshDrawableState(get_jni_env(), wrapper->jobj);
}

JNIEXPORT jlong JNICALL Java_android_widget_RadioButton_native_1constructor(JNIEnv *env, jobject this, jobject context, jobject attrs)
{
	GtkWidget *wrapper = g_object_ref(wrapper_widget_new());
	GtkWidget *button = gtk_check_button_new();
	// set group to make it a radio button
	gtk_check_button_set_group(GTK_CHECK_BUTTON(button), GTK_CHECK_BUTTON(gtk_check_button_new()));
	wrapper_widget_set_child(WRAPPER_WIDGET(wrapper), button);
	wrapper_widget_set_jobject(WRAPPER_WIDGET(wrapper), env, this);
	g_signal_connect(button, "notify::active", G_CALLBACK(on_checked_state_changed), wrapper);
	return _INTPTR(button);
}

JNIEXPORT void JNICALL Java_android_widget_RadioButton_setChecked(JNIEnv *env, jobject this, jboolean checked)
{
	gtk_check_button_set_active(GTK_CHECK_BUTTON(_PTR(_GET_LONG_FIELD(this, "widget"))), checked);
}

JNIEXPORT jboolean JNICALL Java_android_widget_RadioButton_isChecked(JNIEnv *env, jobject this)
{
	return gtk_check_button_get_active(GTK_CHECK_BUTTON(_PTR(_GET_LONG_FIELD(this, "widget"))));
}

static gboolean on_toggled(GtkCheckButton *self, jobject listener)
{
	JNIEnv *env = get_jni_env();
	WrapperWidget *wrapper = WRAPPER_WIDGET(gtk_widget_get_parent(GTK_WIDGET(self)));
	gboolean state = gtk_check_button_get_active(self);
	J__CompoundButton__OnCheckedChangeListener__onCheckedChanged(env, listener, wrapper->jobj, state);
	return FALSE;
}

JNIEXPORT void JNICALL Java_android_widget_RadioButton_setOnCheckedChangeListener(JNIEnv *env, jobject this, jobject listener)
{
	GtkCheckButton *button = GTK_CHECK_BUTTON(_PTR(_GET_LONG_FIELD(this, "widget")));
	g_signal_handlers_disconnect_matched(button, G_SIGNAL_MATCH_FUNC, 0, 0, NULL, on_toggled, NULL);
	if (listener) {
		g_signal_connect(button, "toggled", G_CALLBACK(on_toggled), _REF(listener));
	}
}

JNIEXPORT void JNICALL Java_android_widget_RadioButton_setText(JNIEnv *env, jobject this, jstring text)
{
	GtkCheckButton *button = GTK_CHECK_BUTTON(_PTR(_GET_LONG_FIELD(this, "widget")));
	const char *text_str = text ? (*env)->GetStringUTFChars(env, text, NULL) : NULL;
	gtk_check_button_set_label(button, text_str);
	if (text)
		(*env)->ReleaseStringUTFChars(env, text, text_str);
}
