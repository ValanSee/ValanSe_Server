package com.valanse.valanse.service.MemberProfileService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.message.MemberErrorMessage;
import com.valanse.valanse.domain.Member;
import com.valanse.valanse.domain.MemberProfile;
import com.valanse.valanse.domain.MemberProfileTitle;
import com.valanse.valanse.domain.Title;
import com.valanse.valanse.domain.enums.*;
import com.valanse.valanse.dto.MemberProfile.MemberProfileRequest;
import com.valanse.valanse.repository.MemberProfileRepository;
import com.valanse.valanse.repository.MemberProfileTitleRepository;
import com.valanse.valanse.repository.MemberRepository;
import com.valanse.valanse.repository.TitleRepository;
import com.valanse.valanse.service.PointService.PointService;
import com.valanse.valanse.service.StorageService.StorageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MemberProfileServiceImplTest {

    @InjectMocks
    private MemberProfileServiceImpl memberProfileService;

    @Mock
    private MemberProfileRepository memberProfileRepository;

    @Mock
    private MemberRepository memberRepository;

    @Mock
    private MemberProfileTitleRepository memberProfileTitleRepository;

    @Mock
    private TitleRepository titleRepository;

    @Mock
    private PointService pointService;

    @Mock
    private StorageService storageService;

    private Member member;

    @BeforeEach
    void setupSecurityContext() {
        Authentication authentication = mock(Authentication.class);
        lenient().when(authentication.getName()).thenReturn("1");
        SecurityContext securityContext = mock(SecurityContext.class);
        lenient().when(securityContext.getAuthentication()).thenReturn(authentication);
        SecurityContextHolder.setContext(securityContext);

        member = Member.builder()
                .email("test@email.com")
                .nickname("테스터")
                .name("test")
                .role(Role.USER)
                .build();
    }

    // ───────────────────────────────────────────────
    // [핵심] soft delete 회원 닉네임 재사용 시나리오
    // ───────────────────────────────────────────────

    @Test
    @DisplayName("[핵심] 탈퇴한 회원의 닉네임은 신규 가입자가 사용할 수 있어야 한다")
    void 탈퇴회원_닉네임_신규회원이_재사용_가능() {
        // given
        MemberProfileRequest request = new MemberProfileRequest(
                "탈퇴한닉네임",  // soft delete된 회원이 쓰던 닉네임
                Gender.MALE,
                Age.TWENTY,
                MbtiIe.E,
                MbtiTf.T,
                "ENTP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L))
                .thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L))
                .thenReturn(Optional.empty()); // 신규 가입자 (프로필 없음)
        // soft delete된 회원의 닉네임은 deletedAt IS NULL 조건에서 걸리지 않음
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNull("탈퇴한닉네임"))
                .thenReturn(false);

        // when & then: 예외 없이 정상 저장
        assertDoesNotThrow(() -> memberProfileService.saveOrUpdateProfile(request));
        verify(memberProfileRepository, times(1)).save(any(MemberProfile.class));
    }

    @Test
    @DisplayName("신규 프로필 생성 시 기본 칭호를 지급하고 장착한다")
    void 신규프로필_기본칭호_지급_및_장착() {
        MemberProfileRequest request = new MemberProfileRequest(
                "새싹유저",
                Gender.MALE,
                Age.TWENTY,
                MbtiIe.E,
                MbtiTf.T,
                "ENTP"
        );
        Title defaultTitle = Title.builder()
                .id(1L)
                .code("DEFAULT_SEED")
                .name("밸런스 새싹")
                .tier(TitleTier.BASIC)
                .acquisitionType(TitleAcquisitionType.DEFAULT)
                .build();

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.empty());
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNull("새싹유저")).thenReturn(false);
        when(memberProfileRepository.save(any(MemberProfile.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(titleRepository.findFirstByActiveTrueAndAcquisitionTypeOrderByDisplayOrderAscIdAsc(TitleAcquisitionType.DEFAULT))
                .thenReturn(Optional.of(defaultTitle));

        memberProfileService.saveOrUpdateProfile(request);

        verify(memberProfileTitleRepository).save(argThat(profileTitle ->
                profileTitle.getTitle().equals(defaultTitle)
                        && profileTitle.isEquipped()
                        && profileTitle.getMemberProfile().getNickname().equals("새싹유저")
        ));
    }

    @Test
    @DisplayName("[핵심] 활성 회원이 사용 중인 닉네임은 중복으로 막혀야 한다")
    void 활성회원_닉네임_중복_차단() {
        // given
        MemberProfileRequest request = new MemberProfileRequest(
                "활성회원닉네임",
                Gender.MALE,
                Age.TWENTY,
                MbtiIe.E,
                MbtiTf.T,
                "ENTP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L))
                .thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L))
                .thenReturn(Optional.empty());
        // 활성 회원이 이미 사용 중
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNull("활성회원닉네임"))
                .thenReturn(true);

        // when & then
        ApiException exception = assertThrows(
                ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request)
        );
        assertThat(exception.getMessage()).isEqualTo(MemberErrorMessage.NICKNAME_DUPLICATED.message());
        verify(memberProfileRepository, never()).save(any());
    }

    @Test
    @DisplayName("[핵심] 프로필 수정 시 탈퇴한 회원의 닉네임으로 변경 가능해야 한다")
    void 프로필수정시_탈퇴회원_닉네임으로_변경_가능() {
        // given
        MemberProfile existingProfile = MemberProfile.builder()
                .member(member)
                .nickname("기존닉네임")
                .gender(Gender.MALE)
                .age(Age.TWENTY)
                .mbtiIe(MbtiIe.E)
                .mbtiTf(MbtiTf.T)
                .mbti("ENTP")
                .build();

        MemberProfileRequest request = new MemberProfileRequest(
                "탈퇴한닉네임",  // 탈퇴 회원이 쓰던 닉네임으로 변경 시도
                Gender.MALE,
                Age.TWENTY,
                MbtiIe.E,
                MbtiTf.T,
                "ENTP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L))
                .thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L))
                .thenReturn(Optional.of(existingProfile));
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNull("탈퇴한닉네임"))
                .thenReturn(false); // 탈퇴 회원 닉네임이므로 null 아닌 deletedAt 갖고 있음

        // when & then
        assertDoesNotThrow(() -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(existingProfile.getNickname()).isEqualTo("탈퇴한닉네임");
        verify(memberProfileRepository, times(1)).save(existingProfile);
    }

    @Test
    @DisplayName("[핵심] isAvailableNickname은 soft delete된 회원 닉네임을 사용 가능으로 반환해야 한다")
    void isAvailableNickname_탈퇴회원_닉네임은_사용가능() {
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNullAndMemberIdNot("탈퇴한닉네임", 1L))
                .thenReturn(false);

        assertThat(memberProfileService.isAvailableNickname("탈퇴한닉네임")).isTrue();
    }

    @Test
    @DisplayName("[핵심] isAvailableNickname은 활성 회원 닉네임을 사용 불가로 반환해야 한다")
    void isAvailableNickname_활성회원_닉네임은_사용불가() {
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNullAndMemberIdNot("활성닉네임", 1L))
                .thenReturn(true);

        assertThat(memberProfileService.isAvailableNickname("활성닉네임")).isFalse();
    }

    @Test
    @DisplayName("[이슈 #262] isAvailableNickname은 본인이 현재 사용 중인 닉네임을 사용 가능으로 반환해야 한다")
    void isAvailableNickname_본인_현재닉네임은_사용가능() {
        // given: 로그인 사용자(memberId=1) 본인의 닉네임을 제외하면 중복이 없는 상황
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNullAndMemberIdNot("내닉네임", 1L))
                .thenReturn(false);

        // when & then
        assertThat(memberProfileService.isAvailableNickname("내닉네임")).isTrue();
    }

    @Test
    @DisplayName("[이슈 #262] isAvailableNickname은 다른 활성 회원의 닉네임을 사용 불가로 반환해야 한다")
    void isAvailableNickname_타인_활성닉네임은_사용불가() {
        // given: 로그인 사용자(memberId=1)를 제외하고도 해당 닉네임을 쓰는 다른 활성 회원이 존재
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNullAndMemberIdNot("타인닉네임", 1L))
                .thenReturn(true);

        // when & then
        assertThat(memberProfileService.isAvailableNickname("타인닉네임")).isFalse();
    }

    @Test
    @DisplayName("[이슈 #262] isAvailableNickname은 아무도 쓰지 않는 신규 닉네임을 사용 가능으로 반환해야 한다")
    void isAvailableNickname_신규닉네임은_사용가능() {
        // given: 신규 프로필 생성 단계(본인 프로필 없음)에서도 기존 중복 검사 동작이 유지되어야 함
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNullAndMemberIdNot("아무도안쓰는닉네임", 1L))
                .thenReturn(false);

        // when & then
        assertThat(memberProfileService.isAvailableNickname("아무도안쓰는닉네임")).isTrue();
    }

    // ───────────────────────────────────────────────
    // 기존 시나리오
    // ───────────────────────────────────────────────

    @Test
    @DisplayName("프로필 이미지를 수정하면 새 이미지를 업로드하고 기존 이미지를 삭제한 뒤 회원 이미지 URL을 갱신한다")
    void 프로필이미지_수정_성공() {
        member = Member.builder()
                .email("test@email.com")
                .nickname("테스터")
                .name("test")
                .role(Role.USER)
                .profile_image_url("https://cdn.example.com/member_profile_image/old.png")
                .build();
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "new.png",
                "image/png",
                "image".getBytes()
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(storageService.uploadImage(file, "member_profile_image"))
                .thenReturn("https://cdn.example.com/member_profile_image/new.png");

        var response = memberProfileService.updateProfileImage(file);

        assertThat(response.profile_image_url()).isEqualTo("https://cdn.example.com/member_profile_image/new.png");
        assertThat(member.getProfile_image_url()).isEqualTo("https://cdn.example.com/member_profile_image/new.png");
        verify(storageService).uploadImage(file, "member_profile_image");
        verify(storageService).deleteImageByUrl("https://cdn.example.com/member_profile_image/old.png");
    }

    @Test
    @DisplayName("프로필 이미지 수정 시 회원이 없으면 이미지를 업로드하지 않는다")
    void 프로필이미지_수정_회원없음_실패() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "new.png",
                "image/png",
                "image".getBytes()
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.empty());

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.updateProfileImage(file));

        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.MEMBER_NOT_FOUND.message());
        verify(storageService, never()).uploadImage(any(), any());
        verify(storageService, never()).deleteImageByUrl(any());
    }

    @Test
    @DisplayName("닉네임 변경 없이 MBTI만 수정 - 중복 체크 없이 정상 저장")
    void 닉네임_변경없이_MBTI만_수정_성공() {
        MemberProfile existingProfile = MemberProfile.builder()
                .member(member).nickname("기존닉네임")
                .gender(Gender.MALE).age(Age.TWENTY)
                .mbtiIe(MbtiIe.E).mbtiTf(MbtiTf.T).mbti("ENTP")
                .build();

        MemberProfileRequest request = new MemberProfileRequest(
                "기존닉네임", Gender.MALE, Age.TWENTY, MbtiIe.I, MbtiTf.F, "INFP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(existingProfile));

        memberProfileService.saveOrUpdateProfile(request);

        verify(memberProfileRepository, never()).existsByNicknameAndDeletedAtIsNull(any());
        verify(memberProfileRepository, times(1)).save(any(MemberProfile.class));
        assertThat(existingProfile.getMbti()).isEqualTo("INFP");
    }

    @Test
    @DisplayName("성별·나이·MBTI 없이 신규 프로필 생성 - 비어 있는 값으로 저장")
    void 선택항목_없이_신규_프로필_생성_성공() {
        MemberProfileRequest request = new MemberProfileRequest("선택안함", null, null, null, null, "");

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.empty());
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNull("선택안함")).thenReturn(false);

        memberProfileService.saveOrUpdateProfile(request);

        org.mockito.ArgumentCaptor<MemberProfile> captor = org.mockito.ArgumentCaptor.forClass(MemberProfile.class);
        verify(memberProfileRepository).save(captor.capture());
        MemberProfile saved = captor.getValue();
        assertThat(saved.getGender()).isNull();
        assertThat(saved.getAge()).isNull();
        assertThat(saved.getMbti()).isNull();
        assertThat(saved.getMbtiIe()).isNull();
        assertThat(saved.getMbtiTf()).isNull();
    }

    @Test
    @DisplayName("기존 프로필에서 성별·나이·MBTI 를 비우면 비어 있는 값으로 덮어쓴다")
    void 선택항목_비우기_성공() {
        MemberProfile existingProfile = MemberProfile.builder()
                .member(member).nickname("기존닉네임")
                .gender(Gender.MALE).age(Age.TWENTY)
                .mbtiIe(MbtiIe.E).mbtiTf(MbtiTf.T).mbti("ENTP")
                .build();
        MemberProfileRequest request = new MemberProfileRequest("기존닉네임", null, null, null, null, null);

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(existingProfile));

        memberProfileService.saveOrUpdateProfile(request);

        assertThat(existingProfile.getGender()).isNull();
        assertThat(existingProfile.getAge()).isNull();
        assertThat(existingProfile.getMbti()).isNull();
    }

    @Test
    @DisplayName("MBTI 3글자 입력 - 'MBTI는 4자리여야 합니다' 에러")
    void MBTI_불완전_입력_실패() {
        MemberProfileRequest request = new MemberProfileRequest(
                "테스트닉네임", Gender.MALE, Age.TWENTY, MbtiIe.E, MbtiTf.T, "ENT"
        );
        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.MBTI_INVALID_LENGTH.message());
        verify(memberProfileRepository, never()).save(any());
    }

    @Test
    @DisplayName("MBTI null 입력 - 'MBTI는 4자리여야 합니다' 에러")
    void MBTI_null_입력_실패() {
        MemberProfileRequest request = new MemberProfileRequest(
                "테스트닉네임", Gender.MALE, Age.TWENTY, MbtiIe.E, MbtiTf.T, null
        );
        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.MBTI_INVALID_LENGTH.message());
    }

    @Test
    @DisplayName("IE만 선택하고 TF 미선택 - 'MBTI를 모두 선택해주세요' 에러")
    void MBTI_TF_미선택_실패() {
        MemberProfileRequest request = new MemberProfileRequest(
                "테스트닉네임", Gender.MALE, Age.TWENTY, MbtiIe.E, null, "ENTP"
        );
        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.MBTI_REQUIRED.message());
        verify(memberProfileRepository, never()).save(any());
    }

    @Test
    @DisplayName("TF만 선택하고 IE 미선택 - 'MBTI를 모두 선택해주세요' 에러")
    void MBTI_IE_미선택_실패() {
        MemberProfileRequest request = new MemberProfileRequest(
                "테스트닉네임", Gender.MALE, Age.TWENTY, null, MbtiTf.T, "ENTP"
        );
        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.MBTI_REQUIRED.message());
    }

    @Test
    @DisplayName("프로필 저장 시 닉네임 형식이 올바르지 않으면 에러 코드를 반환한다")
    void 닉네임_형식_유효성_실패() {
        MemberProfileRequest request = new MemberProfileRequest(
                "테스트!",
                Gender.MALE,
                Age.TWENTY,
                MbtiIe.E,
                MbtiTf.T,
                "ENTP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.NICKNAME_INVALID_FORMAT.message());
        verify(memberProfileRepository, never()).findByMemberId(any());
        verify(memberProfileRepository, never()).save(any());
    }

    @Test
    @DisplayName("닉네임 길이는 한글과 영어 모두 16자까지 허용한다")
    void 닉네임_길이_16자까지_허용() {
        assertThat(memberProfileService.isMeaningfulNickname("가나다라마바사아자차카타파하허호")).isTrue();
        assertThat(memberProfileService.isMeaningfulNickname("abcdefghijklmnop")).isTrue();
    }

    @Test
    @DisplayName("닉네임은 한글, 영어, 숫자를 혼용할 수 있다")
    void 닉네임_한글_영어_숫자_혼용_허용() {
        assertThat(memberProfileService.isMeaningfulNickname("가나다abc123")).isTrue();
        assertThat(memberProfileService.isMeaningfulNickname("밸런스User2026")).isTrue();
    }

    @Test
    @DisplayName("닉네임 길이는 한글과 영어 모두 17자부터 거부한다")
    void 닉네임_길이_17자부터_거부() {
        assertThat(memberProfileService.isMeaningfulNickname("가나다라마바사아자차카타파하허호구")).isFalse();
        assertThat(memberProfileService.isMeaningfulNickname("abcdefghijklmnopq")).isFalse();
    }

    @Test
    @DisplayName("프로필 저장 시 금칙어 닉네임이면 에러 코드를 반환한다")
    void 닉네임_금칙어_유효성_실패() {
        MemberProfileRequest request = new MemberProfileRequest(
                "시발",
                Gender.MALE,
                Age.TWENTY,
                MbtiIe.E,
                MbtiTf.T,
                "ENTP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.NICKNAME_NOT_CLEAN.message());
        verify(memberProfileRepository, never()).findByMemberId(any());
        verify(memberProfileRepository, never()).save(any());
    }

    @Test
    @DisplayName("닉네임 변경 시 활성 회원과 중복 - '이미 사용 중인 닉네임입니다' 에러")
    void 닉네임_변경시_활성회원_중복_에러() {
        MemberProfile existingProfile = MemberProfile.builder()
                .member(member).nickname("기존닉네임")
                .gender(Gender.MALE).age(Age.TWENTY)
                .mbtiIe(MbtiIe.E).mbtiTf(MbtiTf.T).mbti("ENTP")
                .build();

        MemberProfileRequest request = new MemberProfileRequest(
                "중복닉네임", Gender.MALE, Age.TWENTY, MbtiIe.E, MbtiTf.T, "ENTP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(existingProfile));
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNull("중복닉네임")).thenReturn(true);

        ApiException ex = assertThrows(ApiException.class,
                () -> memberProfileService.saveOrUpdateProfile(request));
        assertThat(ex.getMessage()).isEqualTo(MemberErrorMessage.NICKNAME_DUPLICATED.message());
        verify(memberProfileRepository, never()).save(any());
    }

    @Test
    @DisplayName("닉네임 변경 - 중복 없음 - 정상 저장")
    void 닉네임_변경_중복없음_성공() {
        MemberProfile existingProfile = MemberProfile.builder()
                .member(member).nickname("기존닉네임")
                .gender(Gender.MALE).age(Age.TWENTY)
                .mbtiIe(MbtiIe.E).mbtiTf(MbtiTf.T).mbti("ENTP")
                .build();

        MemberProfileRequest request = new MemberProfileRequest(
                "새닉네임", Gender.MALE, Age.TWENTY, MbtiIe.E, MbtiTf.T, "ENTP"
        );

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(existingProfile));
        when(memberProfileRepository.existsByNicknameAndDeletedAtIsNull("새닉네임")).thenReturn(false);

        memberProfileService.saveOrUpdateProfile(request);

        verify(memberProfileRepository, times(1)).existsByNicknameAndDeletedAtIsNull("새닉네임");
        verify(memberProfileRepository, times(1)).save(any(MemberProfile.class));
        assertThat(existingProfile.getNickname()).isEqualTo("새닉네임");
    }

    @Test
    @DisplayName("getProfile() 메서드가 포인트 정보를 포함해서 반환하는지 확인")
    void getProfile_포인트_정보_포함_확인() {
        // given
        MemberProfile profile = MemberProfile.builder()
                .member(member)
                .nickname("테스트닉네임")
                .gender(Gender.MALE)
                .age(Age.TWENTY)
                .mbtiIe(MbtiIe.E)
                .mbtiTf(MbtiTf.T)
                .mbti("ENTP")
                .point(100L)
                .build();
        profile.getMemberProfileTitles().add(equippedProfileTitle(profile, "균형의 달인"));

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(profile));

        // when
        var response = memberProfileService.getProfile();

        // then
        assertThat(response).isNotNull();
        assertThat(response.profile()).isNotNull();
        assertThat(response.profile().point()).isEqualTo(100L);
        assertThat(response.profile().nickname()).isEqualTo("테스트닉네임");
        assertThat(response.profile().title()).isEqualTo("균형의 달인");
    }

    @Test
    @DisplayName("getMyProfile() 메서드가 포인트 정보를 포함해서 반환하는지 확인")
    void getMyProfile_포인트_정보_포함_확인() {
        // given
        MemberProfile profile = MemberProfile.builder()
                .member(member)
                .nickname("테스트닉네임")
                .gender(Gender.MALE)
                .age(Age.TWENTY)
                .mbtiIe(MbtiIe.E)
                .mbtiTf(MbtiTf.T)
                .mbti("ENTP")
                .point(150L)
                .build();
        profile.getMemberProfileTitles().add(equippedProfileTitle(profile, "선택의 신"));

        when(memberRepository.findByIdAndDeletedAtIsNull(1L)).thenReturn(Optional.of(member));
        when(memberProfileRepository.findByMemberId(1L)).thenReturn(Optional.of(profile));

        // when
        var response = memberProfileService.getMyProfile();

        // then
        assertThat(response).isNotNull();
        assertThat(response.profile()).isNotNull();
        assertThat(response.profile().point()).isEqualTo(150L);
        assertThat(response.profile().nickname()).isEqualTo("테스트닉네임");
        assertThat(response.profile().title()).isEqualTo("선택의 신");
    }

    private MemberProfileTitle equippedProfileTitle(MemberProfile profile, String titleName) {
        Title title = Title.builder()
                .code(titleName)
                .name(titleName)
                .tier(TitleTier.BASIC)
                .acquisitionType(TitleAcquisitionType.DEFAULT)
                .build();

        MemberProfileTitle profileTitle = MemberProfileTitle.builder()
                .memberProfile(profile)
                .title(title)
                .build();
        profileTitle.equip();

        return profileTitle;
    }
}
