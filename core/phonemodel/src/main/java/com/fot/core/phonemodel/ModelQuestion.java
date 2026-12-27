package com.fot.core.phonemodel;

import android.os.Bundle;

/** One question. It stands alone: the model remembers nothing of an earlier one. */
public final class ModelQuestion {
    public final String system;
    public final String user;
    /** The tools as a JSON list, or empty. */
    public final String tools;
    /** The most tokens that the model may write. */
    public final int output;
    /** Another question follows soon, so the next engine is worth its memory. */
    public final boolean more;

    public ModelQuestion(String system, String user, String tools, int output, boolean more) {
        this.system = system;
        this.user = user;
        this.tools = tools;
        this.output = output;
        this.more = more;
    }

    void write(Bundle b) {
        b.putString("system", system);
        b.putString("user", user);
        b.putString("tools", tools);
        b.putInt("output", output);
        b.putBoolean("more", more);
    }

    static ModelQuestion read(Bundle b) {
        return new ModelQuestion(b.getString("system", ""), b.getString("user", ""), b.getString("tools", ""), b.getInt("output"), b.getBoolean("more"));
    }
}
