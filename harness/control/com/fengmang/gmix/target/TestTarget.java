package com.fengmang.gmix.target;

/**
 * The class the control mixin transforms.
 *
 * <p>
 * It lives in its own package, outside the mixin package, because Mixin refuses
 * to let a class inside a declared mixin package be referenced directly.
 */
public class TestTarget {

    private Object referenceCoord;

    public String work() {
        return "original";
    }

    public Object getReferenceCoord() {
        return referenceCoord;
    }
}