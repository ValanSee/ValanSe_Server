package com.valanse.valanse.controller;

import com.valanse.valanse.domain.Vote;
import com.valanse.valanse.domain.VoteOption;
import com.valanse.valanse.domain.enums.VoteLabel;
import com.valanse.valanse.repository.PointHistoryRepository;
import com.valanse.valanse.repository.VoteOptionRepository;
import com.valanse.valanse.repository.VoteRepository;
import com.valanse.valanse.service.StorageService.StorageService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "server.forward-headers-strategy=framework")
@Transactional
class AnonymousVoteCreateControllerTest {

    private static final String JSON =
            "{\"title\":\"짜장 vs 짬뽕\",\"content\":\"고민\",\"category\":\"FOOD\",\"options\":[\"짜장\",\"짬뽕\"]}";
    private static final String JSON_WITH_IMAGE =
            "{\"title\":\"짜장 vs 짬뽕\",\"category\":\"FOOD\",\"options\":[{\"content\":\"짜장\",\"imageKey\":\"option-a-image\"},{\"content\":\"짬뽕\"}]}";

    @Autowired private MockMvc mockMvc;
    @Autowired private VoteRepository voteRepository;
    @Autowired private VoteOptionRepository voteOptionRepository;
    @Autowired private PointHistoryRepository pointHistoryRepository;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntityManager entityManager;
    @MockBean private StorageService storageService;

    private MockMultipartHttpServletRequestBuilder req(String json, String anonId, String xff) {
        MockMultipartHttpServletRequestBuilder b = multipart("/votes/anonymous");
        b.param("request", json);
        if (anonId != null) b.header("X-Anon-Id", anonId);
        if (xff != null) b.header("X-Forwarded-For", xff);
        return b;
    }

    private ResultActions post(String json, String anonId) throws Exception {
        return mockMvc.perform(req(json, anonId, null));
    }

    @Test
    @DisplayName("토큰 없이 글을 올리면 200이고 비회원 작성자로 저장된다")
    void createWithoutLogin_200_savesAnonymousAuthor() throws Exception {
        String anonId = UUID.randomUUID().toString();
        long points = pointHistoryRepository.count();

        String body = post(JSON, anonId).andExpect(status().isOk())
                .andExpect(jsonPath("$.voteId").isNumber())
                .andReturn().getResponse().getContentAsString();
        JsonNode node = objectMapper.readTree(body);
        entityManager.flush();
        entityManager.clear();
        Vote saved = voteRepository.findById(node.get("voteId").asLong()).orElseThrow();

        assertThat(saved.getMember()).isNull();
        assertThat(saved.getAnonymousId()).isEqualTo(anonId);
        assertThat(saved.getAnonymousIpHash()).hasSize(64);
        assertThat(saved.getCommentGroup()).isNotNull();
        assertThat(pointHistoryRepository.count()).isEqualTo(points);
        assertThat(body).doesNotContain(anonId);
    }

    @Test
    @DisplayName("X-Anon-Id 가 없으면 400")
    void missingAnonId_400() throws Exception {
        post(JSON, null).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("request JSON 이 깨져 있으면 400")
    void malformedRequestJson_400() throws Exception {
        post("{not json", UUID.randomUUID().toString()).andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("이미지를 첨부하면 한 번 업로드하고 옵션 A 에 URL 이 저장된다")
    void withImage_uploadsOnce() throws Exception {
        given(storageService.uploadImage(any(), eq("vote-options"))).willReturn("https://img/a.png");

        String body = mockMvc.perform(req(JSON_WITH_IMAGE, UUID.randomUUID().toString(), null)
                        .file(new MockMultipartFile("option-a-image", "a.png", "image/png", new byte[]{1, 2, 3})))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long voteId = objectMapper.readTree(body).get("voteId").asLong();

        verify(storageService, times(1)).uploadImage(any(), eq("vote-options"));
        VoteOption a = voteOptionRepository.findAll().stream()
                .filter(o -> o.getVote().getId().equals(voteId) && o.getLabel() == VoteLabel.A)
                .findFirst().orElseThrow();
        assertThat(a.getImageUrl()).isEqualTo("https://img/a.png");
    }

    @Test
    @DisplayName("같은 X-Anon-Id 로 4번째 글은 429")
    void fourthPostSameAnonId_429() throws Exception {
        String anonId = UUID.randomUUID().toString();
        for (int i = 0; i < 3; i++) post(JSON, anonId).andExpect(status().isOk());
        post(JSON, anonId).andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("오늘은 더 올릴 수 없어요. 가입하면 계속 올릴 수 있어요"))
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    @DisplayName("같은 IP 로 11번째 글은 429")
    void eleventhPostSameIp_429() throws Exception {
        for (int i = 0; i < 10; i++) {
            mockMvc.perform(req(JSON, UUID.randomUUID().toString(), "9.9.9." + i + ", 1.1.1.1"))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(req(JSON, UUID.randomUUID().toString(), "9.9.9.99, 1.1.1.1"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("삭제된 글도 한도에 포함된다")
    void deletedPostsStillCountTowardLimit() throws Exception {
        String anonId = UUID.randomUUID().toString();
        for (int i = 0; i < 3; i++) post(JSON, anonId).andExpect(status().isOk());
        List<Vote> mine = voteRepository.findAll().stream()
                .filter(v -> anonId.equals(v.getAnonymousId())).toList();
        assertThat(mine).hasSize(3);
        mine.forEach(v -> { v.softDelete(); voteRepository.saveAndFlush(v); });
        post(JSON, anonId).andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("한도 초과면 업로드하지 않는다")
    void rateLimited_doesNotUpload() throws Exception {
        String anonId = UUID.randomUUID().toString();
        for (int i = 0; i < 3; i++) post(JSON, anonId).andExpect(status().isOk());
        mockMvc.perform(req(JSON_WITH_IMAGE, anonId, null)
                        .file(new MockMultipartFile("option-a-image", "a.png", "image/png", new byte[]{1})))
                .andExpect(status().isTooManyRequests());
        verify(storageService, never()).uploadImage(any(), any());
    }

    @Test
    @DisplayName("금칙어가 있으면 400 이고 업로드하지 않는다")
    void forbiddenWord_400_doesNotUpload() throws Exception {
        String json = "{\"title\":\"씨발\",\"category\":\"FOOD\",\"options\":[{\"content\":\"짜장\",\"imageKey\":\"option-a-image\"},{\"content\":\"짬뽕\"}]}";
        mockMvc.perform(req(json, UUID.randomUUID().toString(), null)
                        .file(new MockMultipartFile("option-a-image", "a.png", "image/png", new byte[]{1})))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("올릴 수 없는 표현이 있어요"));
        verify(storageService, never()).uploadImage(any(), any());
    }
}
