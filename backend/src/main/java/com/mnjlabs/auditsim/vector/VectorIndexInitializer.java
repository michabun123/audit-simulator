package com.mnjlabs.auditsim.vector;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** Creates / verifies the MongoDB vector index at startup (never fails startup: lexical retrieval still works). */
@Component
@Order(0)
public class VectorIndexInitializer implements ApplicationRunner {

    private final VectorIndex index;

    public VectorIndexInitializer(VectorIndex index) {
        this.index = index;
    }

    @Override
    public void run(ApplicationArguments args) {
        index.ensureIndex();
    }
}
