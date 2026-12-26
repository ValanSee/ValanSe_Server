package com.valanse.valanse.controller;

import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.StorageService.StorageService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {"server.forward-headers-strategy=framework", "anonymous-create.enabled=false"})
@Transactional
class AnonymousVoteCreateDisabledTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private VoteRepository voteRepository;
    @MockitoBean private StorageService storageService;

    @Test
    @DisplayName("비상 스위치가 꺼져 있으면 403")
    void killSwitchOff_403() throws Exception {
        long before = voteRepository.count();
        mockMvc.perform(multipart("/votes/anonymous")
                        .param("request", "{\"title\":\"t\",\"category\":\"FOOD\",\"options\":[\"a\",\"b\"]}")
                        .header("X-Anon-Id", UUID.randomUUID().toString()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("지금은 로그인 후에 글을 올릴 수 있어요"));
        assertThat(voteRepository.count()).isEqualTo(before);
    }
}
