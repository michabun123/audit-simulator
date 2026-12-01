package com.mnjlabs.auditsim.web;

import com.mnjlabs.auditsim.exception.InvalidCheckException;
import com.mnjlabs.auditsim.service.CheckService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(CheckController.class)
class CheckControllerTest {

    private static final String VALID_DEFINITION = """
            {"name":"n","asOf":"2025-12-31","params":{"t":1},"logic":"AND",
             "conditions":[{"id":"c1","fact":"TURNOVER","period":"2025","op":"GT","value":"${t}","requireVerified":true}]}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    CheckService checks;

    @Test
    void rejectsBadCheckKey() throws Exception {
        mvc.perform(post("/api/checks").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checkKey\":\"lower case\",\"createdBy\":\"me\",\"definition\":" + VALID_DEFINITION + "}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsUnknownFactType() throws Exception {
        mvc.perform(post("/api/checks").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checkKey\":\"K\",\"createdBy\":\"me\",\"definition\":"
                                + VALID_DEFINITION.replace("TURNOVER", "SALARY") + "}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void compileErrorsAreReturnedAsList() throws Exception {
        when(checks.save(anyString(), any(), anyString()))
                .thenThrow(new InvalidCheckException(List.of("c1: unknown parameter 'x'")));

        mvc.perform(post("/api/checks").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"checkKey\":\"K\",\"createdBy\":\"me\",\"definition\":" + VALID_DEFINITION + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0]").value("c1: unknown parameter 'x'"));
    }
}
