package com.mnjlabs.auditsim.engine;

import com.mnjlabs.auditsim.domain.Fact;
import com.mnjlabs.auditsim.domain.FactType;
import com.mnjlabs.auditsim.domain.Method;

import java.util.List;

/** Escalation port: run one (costlier) extractor for one file + fact type and return the file's current facts. */
public interface EvidenceProvider {

    List<Fact> escalate(String fileId, FactType type, Method extractor, RunContext ctx);
}
