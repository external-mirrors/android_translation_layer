package android.atl.annotation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Used by our tool to enforce strong typing for pointers stored in `long`
 * We have a plugin which enforces strong typing on Java side, and then the header
 * generator uses the annotation on the native method to carry the same type to C.
 */
@Retention(RetentionPolicy.CLASS) // necessary as long as we use asm on the jar rather than a plugin
@Target({ElementType.TYPE_USE, ElementType.TYPE_PARAMETER})
public @interface p {
	/**
	 * pointer type, e.g "void *"
	 */
	String value();
}
