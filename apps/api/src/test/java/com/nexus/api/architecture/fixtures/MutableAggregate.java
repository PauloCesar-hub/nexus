package com.nexus.api.architecture.fixtures;

/** WRONG on purpose: load-modify-save mutator. Plain class - NOT an @Entity. */
public class MutableAggregate {

    private String title;
    private long version;

    public static MutableAggregate create(String title) {
        MutableAggregate a = new MutableAggregate();
        a.title = title;   // static factory: allowed
        return a;
    }

    public String title() {
        return title;
    }

    public long version() {
        return version;
    }

    public void rename(String newTitle) {
        this.title = newTitle;
    }
}
