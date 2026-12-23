package com.decathlon.tzatziki.parallel;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * To be put on the classes whose steps use something that can't be isolated per lane. When the scenarios are executed in
 * parallel, the ones having at least one of these steps run one after the other, but still next to all the others.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface SharedResource {

    /**
     * @return the name of the property which, once set to true, isolates the resource per lane: nothing has to wait anymore
     */
    String unless() default "";
}
