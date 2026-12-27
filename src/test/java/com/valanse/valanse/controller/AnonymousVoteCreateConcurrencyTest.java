package com.valanse.valanse.controller;

import com.valanse.valanse.service.StorageService.StorageService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;

/**
 * 같은 X-Anon-Id 로 동시에 올려도 24시간 3개 한도가 지켜지는지 검증합니다.
 * 요청마다 실제로 커밋돼야 하므로 테스트 전체를 감싸는 트랜잭션을 쓰지 않고, 끝나고 직접 지웁니다.
 * 업로드(느린 R2)를 흉내 내 요청 하나가 트랜잭션 안에서 오래 걸리게 해 경쟁 구간을 넓힙니다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "server.forward-headers-strategy=framework")
class AnonymousVoteCreateConcurrencyTest {

    private static final String JSON_WITH_IMAGE =
            "{\"title\":\"동시 요청\",\"category\":\"FOOD\",\"options\":[{\"content\":\"짜장\",\"imageKey\":\"option-a-image\"},{\"content\":\"짬뽕\"}]}";
    private static final int THREADS = 6;

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @MockitoBean private StorageService storageService;

    private final String anonId = UUID.randomUUID().toString();

    @AfterEach
    void cleanUp() {
        List<Long> ids = jdbcTemplate.queryForList("select id from vote where anonymous_id = ?", Long.class, anonId);
        for (Long id : ids) {
            jdbcTemplate.update("delete from comment_group where vote_id = ?", id);
            jdbcTemplate.update("delete from vote_option where vote_id = ?", id);
            jdbcTemplate.update("delete from vote where id = ?", id);
        }
    }

    @Test
    @DisplayName("같은 X-Anon-Id 로 동시에 6번 올리면 정확히 3개만 성공하고 나머지는 429")
    void parallelRequestsRespectDailyLimit() throws Exception {
        given(storageService.uploadImage(any(), eq("vote-options"))).willAnswer(invocation -> {
            Thread.sleep(150);
            return "https://img/a.png";
        });

        CountDownLatch ready = new CountDownLatch(THREADS);
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            Callable<Integer> task = () -> {
                ready.countDown();
                go.await();
                return mockMvc.perform(multipart("/votes/anonymous")
                                .file(new MockMultipartFile("option-a-image", "a.png", "image/png", new byte[]{1, 2, 3}))
                                .param("request", JSON_WITH_IMAGE)
                                .header("X-Anon-Id", anonId))
                        .andReturn().getResponse().getStatus();
            };
            futures.add(pool.submit(task));
        }
        ready.await();
        go.countDown();

        int ok = 0;
        int limited = 0;
        for (Future<Integer> future : futures) {
            int status = future.get();
            if (status == 200) ok++;
            else if (status == 429) limited++;
        }
        pool.shutdownNow();

        assertThat(ok).isEqualTo(3);
        assertThat(limited).isEqualTo(THREADS - 3);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from vote where anonymous_id = ?", Integer.class, anonId)).isEqualTo(3);
    }
}
