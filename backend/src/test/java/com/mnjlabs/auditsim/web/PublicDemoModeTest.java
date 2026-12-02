package com.mnjlabs.auditsim.web;

import com.mnjlabs.auditsim.demo.SyntheticDataGenerator;
import com.mnjlabs.auditsim.repository.RunRepository;
import com.mnjlabs.auditsim.service.CheckService;
import com.mnjlabs.auditsim.service.RunService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Internet-facing demo: no data generator, and a visitor can never exceed the capped AI budget. */
@WebMvcTest({DemoController.class, RunController.class})
@TestPropertySource(properties = {"audit.demo.public-mode=true", "audit.demo.public-max-model-calls=20"})
class PublicDemoModeTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    SyntheticDataGenerator generator;
    @MockitoBean
    RunService runService;
    @MockitoBean
    RunRepository runs;
    @MockitoBean
    CheckService checks;

    @Test
    void configTellsTheUiItIsPublic() throws Exception {
        mvc.perform(get("/api/demo/config"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.publicMode").value(true))
                .andExpect(jsonPath("$.maxModelCalls").value(20));
    }

    @Test
    void generatorIsForbidden() throws Exception {
        mvc.perform(post("/api/demo/synthetic?count=1000000"))
                .andExpect(status().isForbidden());
        verify(generator, never()).generate(anyInt());
    }

    @Test
    void aiBudgetIsCappedWhateverTheVisitorAsks() throws Exception {
        mvc.perform(post("/api/checks/1/runs").contentType(MediaType.APPLICATION_JSON)
                .content("{\"maxModelCalls\":100000,\"verifySample\":1000}"));
        verify(runService).run(anyLong(), eq(20), eq(10));
    }
}
