package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.check.CheckDefinition.Logic;
import com.mnjlabs.auditsim.domain.Truth;

import java.util.Collection;

/** Kleene three-valued logic. AND: any FALSE → FALSE, all TRUE → TRUE, else UNKNOWN. OR is the dual. */
public final class Logic3 {

    private Logic3() {
    }

    public static Truth combine(Logic logic, Collection<Truth> values) {
        Truth dominant = logic == Logic.AND ? Truth.FALSE : Truth.TRUE;
        Truth neutral = logic == Logic.AND ? Truth.TRUE : Truth.FALSE;
        boolean unknown = false;
        for (Truth t : values) {
            if (t == dominant) {
                return dominant;
            }
            if (t != neutral) {
                unknown = true;
            }
        }
        return unknown ? Truth.UNKNOWN : neutral;
    }
}
