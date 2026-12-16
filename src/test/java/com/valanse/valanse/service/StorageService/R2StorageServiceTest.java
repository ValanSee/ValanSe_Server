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

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class R2StorageServiceTest {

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
    void webp_시그니처와_서브청크가_올바르면_업로드한다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "sample.webp",
                "image/webp",
                webpBytes("VP8 ")
        );

        String imageUrl = storageService.uploadImage(file, "images");

        assertThat(imageUrl).endsWith(".webp");
        verify(s3Client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    void webp_서브청크_타입이_올바르지_않으면_업로드하지_않는다() {
        MockMultipartFile file = new MockMultipartFile(
                "file",
                "fake.webp",
                "image/webp",
                webpBytes("XXXX")
        );

        ApiException exception = assertThrows(ApiException.class, () -> storageService.uploadImage(file, "images"));

        assertThat(exception.getMessage()).isEqualTo(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message());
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

    private byte[] webpBytes(String chunkType) {
        byte[] header = new byte[16];
        System.arraycopy(new byte[]{0x52, 0x49, 0x46, 0x46}, 0, header, 0, 4); // RIFF
        System.arraycopy(new byte[]{0x00, 0x00, 0x00, 0x00}, 0, header, 4, 4); // size (무시됨)
        System.arraycopy(new byte[]{0x57, 0x45, 0x42, 0x50}, 0, header, 8, 4); // WEBP
        System.arraycopy(chunkType.getBytes(StandardCharsets.US_ASCII), 0, header, 12, 4);
        return header;
    }
}
