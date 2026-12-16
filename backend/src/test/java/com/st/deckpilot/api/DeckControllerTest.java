package com.st.deckpilot.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class DeckControllerTest {

    @Autowired
    MockMvc mvc;

    @Test
    void sampleThenRenderReturnsPptx() throws Exception {
        String sample = mvc.perform(get("/api/decks/sample")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        MvcResult res = mvc.perform(post("/api/decks/render").contentType(MediaType.APPLICATION_JSON).content(sample))
                .andExpect(status().isOk()).andReturn();

        byte[] body = res.getResponse().getContentAsByteArray();
        assertThat(body.length).isGreaterThan(10_000);
        // .pptx is a zip -> starts with "PK"
        assertThat(body[0]).isEqualTo((byte) 'P');
        assertThat(body[1]).isEqualTo((byte) 'K');
        assertThat(res.getResponse().getHeader("Content-Disposition")).contains(".pptx");
    }

    @Test
    void invalidDeckGets400WithDetails() throws Exception {
        mvc.perform(post("/api/decks/render").contentType(MediaType.APPLICATION_JSON).content("{\"schemaVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_deck"))
                .andExpect(jsonPath("$.details").isNotEmpty());
    }

    @Test
    void malformedJsonGets400() throws Exception {
        mvc.perform(post("/api/decks/render").contentType(MediaType.APPLICATION_JSON).content("{nope"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_json"));
    }
}
