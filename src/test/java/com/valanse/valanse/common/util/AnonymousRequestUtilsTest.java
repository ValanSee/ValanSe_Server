package com.valanse.valanse.common.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class AnonymousRequestUtilsTest {

    private MockHttpServletRequest req(String xff) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.setRemoteAddr("172.18.0.1");
        if (xff != null) {
            r.addHeader("X-Forwarded-For", xff);
        }
        return r;
    }

    @Test
    void absentHeader_usesRemoteAddr() {
        assertThat(AnonymousRequestUtils.clientIp(req(null))).isEqualTo("172.18.0.1");
        assertThat(AnonymousRequestUtils.clientIp(req("  "))).isEqualTo("172.18.0.1");
    }

    @Test
    void singleValue() {
        assertThat(AnonymousRequestUtils.clientIp(req("1.1.1.1"))).isEqualTo("1.1.1.1");
    }

    @Test
    void multipleValues_lastTrimmed() {
        assertThat(AnonymousRequestUtils.clientIp(req("9.9.9.9 ,  2.2.2.2 ,  1.1.1.1  "))).isEqualTo("1.1.1.1");
        assertThat(AnonymousRequestUtils.clientIp(req("9.9.9.9, 1.1.1.1, "))).isEqualTo("1.1.1.1");
    }
}
