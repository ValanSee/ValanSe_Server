package com.valanse.valanse.service.StorageService;

import com.valanse.valanse.common.api.ApiException;
import com.valanse.valanse.common.config.R2Properties;
import com.valanse.valanse.common.message.StorageErrorMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
/**
 * Cloudflare R2에 이미지 파일을 업로드하고 공개 URL을 생성하는 스토리지 서비스 코드입니다.
 */
public class R2StorageService implements StorageService {

    private static final long MAX_IMAGE_SIZE = 5 * 1024 * 1024;
    private static final Set<String> ALLOWED_IMAGE_TYPES = Set.of(
            "image/jpeg",
            "image/png",
            "image/webp",
            "image/gif"
    );
    private static final long MAX_IMAGE_PIXELS = 4096L * 4096L;
    private static final int WEBP_SIGNATURE_LENGTH = 16;
    private static final byte[] RIFF_SIGNATURE = {0x52, 0x49, 0x46, 0x46};
    private static final byte[] WEBP_SIGNATURE = {0x57, 0x45, 0x42, 0x50};
    private static final Set<String> WEBP_CHUNK_TYPES = Set.of("VP8 ", "VP8L", "VP8X");
    private static final Map<String, String> IMAGEIO_FORMAT_TO_CONTENT_TYPE = Map.of(
            "jpeg", "image/jpeg",
            "jpg", "image/jpeg",
            "png", "image/png",
            "gif", "image/gif"
    );

    private final S3Client s3Client;
    private final R2Properties properties;

    /**
     * 이미지 파일을 검증한 뒤 Cloudflare R2에 업로드하고 공개 URL을 반환하는 메서드입니다.
     */
    @Override
    public String uploadImage(MultipartFile file, String directory) {
        validateImage(file);

        String objectKey = buildObjectKey(file, directory);
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.getBucket())
                .key(objectKey)
                .contentType(file.getContentType())
                .contentLength(file.getSize())
                .build();

        try {
            s3Client.putObject(request, RequestBody.fromInputStream(file.getInputStream(), file.getSize()));
        } catch (IOException e) {
            throw new ApiException(StorageErrorMessage.IMAGE_FILE_READ_FAILED.message(), HttpStatus.BAD_REQUEST);
        } catch (S3Exception e) {
            log.warn(
                    "R2 image upload failed. bucket={}, key={}, statusCode={}, errorCode={}, requestId={}, message={}",
                    properties.getBucket(),
                    objectKey,
                    e.statusCode(),
                    e.awsErrorDetails() != null ? e.awsErrorDetails().errorCode() : null,
                    e.requestId(),
                    e.awsErrorDetails() != null ? e.awsErrorDetails().errorMessage() : e.getMessage()
            );
            throw new ApiException(StorageErrorMessage.IMAGE_UPLOAD_FAILED.message(), HttpStatus.BAD_GATEWAY);
        }

        return properties.getPublicUrl().replaceAll("/+$", "") + "/" + objectKey;
    }

    @Override
    public void deleteImageByUrl(String imageUrl) {
        String objectKey = extractObjectKey(imageUrl);
        if (!StringUtils.hasText(objectKey)) {
            return;
        }

        DeleteObjectRequest request = DeleteObjectRequest.builder()
                .bucket(properties.getBucket())
                .key(objectKey)
                .build();

        try {
            s3Client.deleteObject(request);
        } catch (S3Exception e) {
            log.warn(
                    "R2 image delete failed. bucket={}, key={}, statusCode={}, errorCode={}, requestId={}, message={}",
                    properties.getBucket(),
                    objectKey,
                    e.statusCode(),
                    e.awsErrorDetails() != null ? e.awsErrorDetails().errorCode() : null,
                    e.requestId(),
                    e.awsErrorDetails() != null ? e.awsErrorDetails().errorMessage() : e.getMessage()
            );
            throw new ApiException(StorageErrorMessage.IMAGE_DELETE_FAILED.message(), HttpStatus.BAD_GATEWAY);
        }
    }

    private void validateImage(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ApiException(StorageErrorMessage.IMAGE_FILE_REQUIRED.message(), HttpStatus.BAD_REQUEST);
        }

        if (file.getSize() > MAX_IMAGE_SIZE) {
            throw new ApiException(StorageErrorMessage.IMAGE_SIZE_EXCEEDED.message(), HttpStatus.BAD_REQUEST);
        }

        String contentType = file.getContentType();
        if (!ALLOWED_IMAGE_TYPES.contains(contentType)) {
            throw new ApiException(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message(), HttpStatus.BAD_REQUEST);
        }

        if (!matchesDeclaredContentType(file, contentType)) {
            throw new ApiException(StorageErrorMessage.IMAGE_CONTENT_TYPE_INVALID.message(), HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * 실제 파일 내용이 선언한 Content-Type과 같은 포맷으로 디코딩되는지 검증하는 메서드입니다.
     * jpg/png/gif는 ImageIO로 해상도 확인 후 실제 디코딩까지 확인합니다. webp는 JDK 표준
     * ImageIO가 디코딩을 지원하지 않아 매직바이트(RIFF/WEBP 시그니처 + 서브청크 타입)와
     * RIFF 헤더에 적힌 전체 크기가 실제 파일 크기와 일치하는지까지만 확인합니다.
     *
     * @MX:DEBT: webp는 실제 디코딩이 아닌 매직바이트·크기·서브청크 타입 확인까지만 수행
     * @MX:CEILING: RIFF/WEBP 헤더, 선언된 전체 크기, VP8/VP8L/VP8X 서브청크가 모두 일치하는
     *              범위까지만 안전 — 서브청크 내부 데이터 자체의 유효성은 보장하지 않음
     * @MX:UPGRADE: webp 디코더 의존성(예: TwelveMonkeys ImageIO WebP 플러그인)이 추가되면
     *              jpg/png/gif와 동일하게 실제 디코딩 검증으로 올릴 것
     */
    private boolean matchesDeclaredContentType(MultipartFile file, String contentType) {
        if ("image/webp".equals(contentType)) {
            return hasValidWebpSignature(file);
        }
        return isDecodableAs(file, contentType);
    }

    private boolean isDecodableAs(MultipartFile file, String contentType) {
        try (InputStream inputStream = file.getInputStream();
             ImageInputStream imageInputStream = ImageIO.createImageInputStream(inputStream)) {
            if (imageInputStream == null) {
                return false;
            }

            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInputStream);
            while (readers.hasNext()) {
                ImageReader reader = readers.next();
                try {
                    String detectedContentType = IMAGEIO_FORMAT_TO_CONTENT_TYPE.get(
                            reader.getFormatName().toLowerCase(Locale.ROOT)
                    );
                    if (!contentType.equals(detectedContentType)) {
                        continue;
                    }
                    reader.setInput(imageInputStream, true, true);

                    long pixelCount = (long) reader.getWidth(0) * (long) reader.getHeight(0);
                    if (pixelCount > MAX_IMAGE_PIXELS) {
                        throw new ApiException(
                                StorageErrorMessage.IMAGE_DIMENSION_EXCEEDED.message(), HttpStatus.BAD_REQUEST
                        );
                    }

                    return reader.read(0) != null;
                } catch (IOException e) {
                    return false;
                } finally {
                    reader.dispose();
                }
            }
        } catch (IOException e) {
            throw new ApiException(StorageErrorMessage.IMAGE_FILE_READ_FAILED.message(), HttpStatus.BAD_REQUEST);
        }

        return false;
    }

    private boolean hasValidWebpSignature(MultipartFile file) {
        byte[] header;
        try (InputStream inputStream = file.getInputStream()) {
            header = inputStream.readNBytes(WEBP_SIGNATURE_LENGTH);
        } catch (IOException e) {
            throw new ApiException(StorageErrorMessage.IMAGE_FILE_READ_FAILED.message(), HttpStatus.BAD_REQUEST);
        }

        if (header.length < WEBP_SIGNATURE_LENGTH || !startsWith(header, RIFF_SIGNATURE)) {
            return false;
        }

        long declaredFileSize = ((header[4] & 0xFFL))
                | ((header[5] & 0xFFL) << 8)
                | ((header[6] & 0xFFL) << 16)
                | ((header[7] & 0xFFL) << 24);
        if (declaredFileSize + 8 != file.getSize()) {
            return false;
        }

        for (int i = 0; i < WEBP_SIGNATURE.length; i++) {
            if (header[8 + i] != WEBP_SIGNATURE[i]) {
                return false;
            }
        }

        String chunkType = new String(header, 12, 4, StandardCharsets.US_ASCII);
        return WEBP_CHUNK_TYPES.contains(chunkType);
    }

    private boolean startsWith(byte[] header, byte[] signature) {
        for (int i = 0; i < signature.length; i++) {
            if (header[i] != signature[i]) {
                return false;
            }
        }
        return true;
    }

    private String buildObjectKey(MultipartFile file, String directory) {
        String cleanDirectory = StringUtils.hasText(directory)
                ? directory.replaceAll("^/+|/+$", "")
                : "images";
        String extension = StringUtils.getFilenameExtension(file.getOriginalFilename());
        String filename = extension == null
                ? UUID.randomUUID().toString()
                : UUID.randomUUID() + "." + extension.toLowerCase();

        return cleanDirectory + "/" + filename;
    }

    private String extractObjectKey(String imageUrl) {
        if (!StringUtils.hasText(imageUrl)) {
            return null;
        }

        String publicUrl = properties.getPublicUrl().replaceAll("/+$", "");
        String prefix = publicUrl + "/";
        if (!imageUrl.startsWith(prefix)) {
            return null;
        }

        String objectKey = imageUrl.substring(prefix.length());
        if (!StringUtils.hasText(objectKey)) {
            return null;
        }

        return URLDecoder.decode(objectKey, StandardCharsets.UTF_8);
    }
}
