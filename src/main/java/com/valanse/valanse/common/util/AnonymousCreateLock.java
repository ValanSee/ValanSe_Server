package com.valanse.valanse.common.util;

import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 비회원 글 작성의 "개수 확인 후 저장" 구간을 같은 X-Anon-Id·같은 IP 해시끼리 직렬화합니다.
 * 락은 트랜잭션 바깥에서 잡고 트랜잭션이 커밋된 뒤에 풀어야, 다음 요청이 방금 저장된 글을 보고 한도를 셉니다.
 *
 * 주의: JVM 안에서만 동작하는 단일 인스턴스 보호입니다(서버가 여러 대로 늘면 DB 수준 직렬화가 필요합니다).
 * 고정 개수의 락 배열에 키 해시를 대응시켜(striping) 메모리가 늘지 않습니다. 서로 다른 키가 같은 락을 쓸 수 있지만 정확성에는 영향이 없습니다.
 * 두 락은 항상 인덱스 오름차순으로 잡아 교착을 막습니다.
 */
@Component
public class AnonymousCreateLock {

    private static final int STRIPES = 1024;

    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];

    public AnonymousCreateLock() {
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new ReentrantLock();
        }
    }

    public <T> T withLocks(String anonId, String ipHash, Supplier<T> action) {
        int a = stripe("a:" + anonId);
        int b = stripe("i:" + ipHash);
        int first = Math.min(a, b);
        int second = Math.max(a, b);
        locks[first].lock();
        try {
            if (second != first) {
                locks[second].lock();
            }
            try {
                return action.get();
            } finally {
                if (second != first) {
                    locks[second].unlock();
                }
            }
        } finally {
            locks[first].unlock();
        }
    }

    private static int stripe(String key) {
        return Math.floorMod(key.hashCode() * 0x9E3779B1, STRIPES);
    }
}
