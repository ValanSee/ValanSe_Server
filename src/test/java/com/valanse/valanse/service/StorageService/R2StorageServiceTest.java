package com.valanse.valanse.service.StorageService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.config.R2Properties;
import com.valanse.valanse.common.message.StorageErrorMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.zip.CRC32;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class R2StorageServiceTest {

    // libwebp 공식 테스트 데이터(webmproject/libwebp-test-data, small_1x1.webp)의 실제 바이트.
    // 1x1 픽셀 VP8(손실) webp 파일이며, 진짜로 디코딩되는 webp 검증용 고정 데이터로만 사용한다.
    private static final byte[] REAL_WEBP_1X1 = Base64.getDecoder().decode(
            "UklGRlYAAABXRUJQVlA4IDoAAADwAgCdASoBAAEAAEcIhYWIhYSIAgICdaoD+AP6Ag1NGAD+/vNYf/5"
                    + "gZt2KO//mBv/80F4SW6//zLwASUNNVAgAAAB0ZXN0MXgxAA=="
    );

    private S3Client s3Client;
    private R2StorageService storageService;

    @BeforeEach
    void setUp() {
        s3Client = mock(S3Client.class);

        R2Properties properties = new R2Properties();
        properties.setBucket("test-bucket");
        properties.setPublicUrl("https://cdn.example.com/");

        storageService = new R2StorageService(s3Client, properties);
    }

    @Test
    void 이미지를_R2에_업로드하고_공개_URL을_반환한다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample.png",
                "image/png",
                realImageBytes("png")
        );

        String imageUrl = storageService.uploadImage(file, "images");

        assertThat(imageUrl).startsWith("https://cdn.example.com/images/");
        assertThat(imageUrl).endsWith(".png");
        verify(s3Client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 이미지가_아닌_파일은_업로드하지_않는다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample.txt",
                "text/plain",
                "text".getBytes()
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));
        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message());
    }

    @Test
    void Content_Type을_이미지로_속여도_실제_내용이_이미지가_아니면_업로드하지_않는다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "fake.png",
                "image/png",
                "<script>alert(1)</script>".getBytes()
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message());
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 실제_파일_형식과_선언한_Content_Type이_다르면_업로드하지_않는다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "fake.png",
                "image/png",
                realImageBytes("jpeg")
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message());
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 매직바이트만_맞고_실제로_디코딩할_수_없는_손상된_이미지는_업로드하지_않는다() {
        byte[] truncated = new byte[8];
        System.arraycopy(realImageBytes("png"), 0, truncated, 0, 8);

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "broken.png",
                "image/png",
                truncated
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message());
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 실제_webp_이미지는_디코딩_검증을_통과해_업로드한다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample.webp",
                "image/webp",
                REAL_WEBP_1X1
        );

        String imageUrl = storageService.uploadImage(file, "images");

        assertThat(imageUrl).endsWith(".webp");
        verify(s3Client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 헤더와_크기는_맞지만_실제로_디코딩할_수_없는_webp는_업로드하지_않는다() {
        // RIFF/WEBP 시그니처, 서브청크 타입(VP8 ), 선언된 전체 크기는 모두 정상이지만
        // 실제 VP8 비트스트림이 아닌 0으로 채워진 더미 바이트 — 매직바이트만으로는 걸러지지 않고
        // 실제 디코딩을 시도해야만 걸러지는 손상 사례
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "fake.webp",
                "image/webp",
                webpBytes("VP8 ", 24, null)
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message());
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 서브청크_데이터가_아예_없는_webp는_업로드하지_않는다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "fake.webp",
                "image/webp",
                webpBytes("VP8 ", 16, null)
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message());
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 선언된_해상도가_상한을_넘으면_디코딩하지_않고_업로드하지_않는다() throws IOException {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "huge.png",
                "image/png",
                pngWithClaimedDimensions(50_000, 50_000)
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_DIMENSION_EXCEEDED.message());
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void 이미지가_5MB를_초과하면_업로드하지_않는다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "large.png",
                "image/png",
                new byte[5 * 1024 * 1024 + 1]
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_SIZE_EXCEEDED.message());
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void R2_공개_URL이면_object_key를_추출해_이미지를_삭제한다() {
        storageService.deleteImageByUrl("https://cdn.example.com/member_profile_image/old.png");

        verify(s3Client).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void R2_공개_URL이_아니면_이미지를_삭제하지_않는다() {
        storageService.deleteImageByUrl("https://k.kakaocdn.net/profile/image.png");

        verify(s3Client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    private byte[] realImageBytes(String formatName) {
        try {
            BufferedImage image = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, formatName, output);
            return output.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * totalLength 길이의 webp 바이트 배열을 만든다. declaredSizeOverride가 null이면 RIFF
     * 크기 필드를 totalLength - 8(올바른 값)로 채우고, 값이 주어지면 그 값을 그대로 써서
     * 실제 파일 크기와 다른 RIFF 크기를 의도적으로 재현할 수 있게 한다.
     */
    private byte[] webpBytes(String chunkType, int totalLength, Integer declaredSizeOverride) {
        byte[] data = new byte[totalLength];
        data[0] = 0x52;
        data[1] = 0x49;
        data[2] = 0x46;
        data[3] = 0x46; // RIFF

        int declaredSize = declaredSizeOverride != null ? declaredSizeOverride : totalLength - 8;
        data[4] = (byte) (declaredSize & 0xFF);
        data[5] = (byte) ((declaredSize >> 8) & 0xFF);
        data[6] = (byte) ((declaredSize >> 16) & 0xFF);
        data[7] = (byte) ((declaredSize >> 24) & 0xFF);

        data[8] = 0x57;
        data[9] = 0x45;
        data[10] = 0x42;
        data[11] = 0x50; // WEBP

        System.arraycopy(chunkType.getBytes(StandardCharsets.US_ASCII), 0, data, 12, 4);
        return data;
    }

    /**
     * IHDR에 width/height만 크게 선언하고 IDAT 없이 IEND로 끝나는 PNG를 만든다.
     * 헤더만으로 가로·세로를 읽는 getWidth()/getHeight()는 성공하지만, 실제 픽셀
     * 디코딩(read)은 하지 않고도 해상도 상한 검사를 재현할 수 있게 해준다.
     */
    private byte[] pngWithClaimedDimensions(int width, int height) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});

        ByteArrayOutputStream ihdrData = new ByteArrayOutputStream();
        ihdrData.write(intToBytesBE(width));
        ihdrData.write(intToBytesBE(height));
        ihdrData.write(new byte[]{8, 2, 0, 0, 0}); // bitDepth=8, colorType=2(RGB), compression/filter/interlace=0
        writeChunk(output, "IHDR", ihdrData.toByteArray());

        writeChunk(output, "IEND", new byte[0]);
        return output.toByteArray();
    }

    private void writeChunk(ByteArrayOutputStream output, String type, byte[] data) throws IOException {
        byte[] typeBytes = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(typeBytes);
        crc.update(data);

        output.write(intToBytesBE(data.length));
        output.write(typeBytes);
        output.write(data);
        output.write(intToBytesBE((int) crc.getValue()));
    }

    private byte[] intToBytesBE(int value) {
        return new byte[]{
                (byte) (value >> 24), (byte) (value >> 16), (byte) (value >> 8), (byte) value
        };
    }
}
