package com.google.errorprone.annotations;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Stub：play-services 引用了 Google 內部未公開的此註解，
 * 缺定義時執行期雖會被忽略，補定義讓 dex 引用完整。
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface RestrictedInheritance {
    String explanation() default "";
    String link() default "";
    String allowedOnPath() default "";
    Class<?>[] allowlistAnnotations() default {};
}
