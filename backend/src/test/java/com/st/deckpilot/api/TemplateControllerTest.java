package com.st.deckpilot.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class TemplateControllerTest {

    @Autowired
    MockMvc mvc;

    private String deckJson;
    private byte[] templateBytes;

    @BeforeEach
    void setUp() throws Exception {
        deckJson = mvc.perform(get("/api/decks/sample")).andReturn().getResponse().getContentAsString();
        templateBytes = mvc.perform(post("/api/decks/render").contentType(MediaType.APPLICATION_JSON).content(deckJson))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
    }

    private MockMultipartFile templateFile(String name, byte[] bytes) {
        return new MockMultipartFile("template", name, "application/octet-stream", bytes);
    }

    @Test
    void renderWithTemplateReturnsPptx() throws Exception {
        MvcResult res = mvc.perform(multipart("/api/decks/render-with-template")
                        .file(templateFile("brand.pptx", templateBytes))
                        .param("deck", deckJson))
                .andExpect(status().isOk()).andReturn();
        byte[] body = res.getResponse().getContentAsByteArray();
        assertThat(body.length).isGreaterThan(10_000);
        assertThat(body[0]).isEqualTo((byte) 'P');
        assertThat(body[1]).isEqualTo((byte) 'K');
    }

    @Test
    void inspectReturnsLayoutsAndMapping() throws Exception {
        mvc.perform(multipart("/api/templates/inspect").file(templateFile("brand.pptx", templateBytes)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layouts").isNotEmpty())
                .andExpect(jsonPath("$.mapping.bullets").exists());
    }

    @Test
    void potxIsRejectedWithHelpfulMessage() throws Exception {
        mvc.perform(multipart("/api/templates/inspect").file(templateFile("brand.potx", templateBytes)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_template"));
    }

    @Test
    void nonZipFileIsRejected() throws Exception {
        mvc.perform(multipart("/api/templates/inspect").file(templateFile("fake.pptx", "hello world".getBytes())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_template"));
    }

    @Test
    void invalidDeckStillGets400() throws Exception {
        mvc.perform(multipart("/api/decks/render-with-template")
                        .file(templateFile("brand.pptx", templateBytes))
                        .param("deck", "{\"schemaVersion\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_deck"));
    }

    @Test
    void missingTemplatePartGets400() throws Exception {
        mvc.perform(multipart("/api/decks/render-with-template").param("deck", deckJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("missing_field"));
    }
}
