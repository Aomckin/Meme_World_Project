package world.lab;

import java.net.URI;
import java.util.Arrays;
import java.util.Random;
import org.gaul.s3proxy.S3Proxy;
import org.gaul.s3proxy.auth.AuthenticationType;
import org.gaul.s3proxy.nio2blob.TransientNio2BlobStore;
import org.junit.jupiter.api.*;
import software.amazon.awssdk.auth.credentials.*;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import static org.junit.jupiter.api.Assertions.*;

/** Exercise actual S3 requests against an in-memory, loopback-only server, never the user's storage. */
class ObjectStorageTest {
    private static final String BUCKET = "world-media-lab";
    private static final String KEY = "attempt/sample.bin";
    private static S3Proxy server;
    private static S3Client client;

    @BeforeAll static void start() throws Exception {
        server = S3Proxy.builder().endpoint(URI.create("http://127.0.0.1:0"))
                .blobStore(new TransientNio2BlobStore()).metricsEnabled(false)
                .awsAuthentication(AuthenticationType.AWS_V4, "local-only", "synthetic-fixture").build();
        server.start();
        client = S3Client.builder().region(Region.US_EAST_1).forcePathStyle(true)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("local-only", "synthetic-fixture")))
                .endpointOverride(URI.create("http://127.0.0.1:" + server.getPort())).build();
        client.createBucket(b -> b.bucket(BUCKET));
    }

    @AfterAll static void stop() throws Exception {
        try { if (client != null) client.close(); }
        finally { if (server != null) server.stop(); }
    }

    @Test void privateObjectRoundTripAndRepeatableCompensation() {
        byte[] bytes = new byte[]{1, 2, 3, 4};
        client.putObject(b -> b.bucket(BUCKET).key(KEY), RequestBody.fromBytes(bytes));
        assertArrayEquals(bytes, client.getObjectAsBytes(b -> b.bucket(BUCKET).key(KEY)).asByteArray());
        for (int i = 0; i < 2; i++) client.deleteObject(b -> b.bucket(BUCKET).key(KEY));
        assertEquals(404, assertThrows(S3Exception.class,
            () -> client.headObject(b -> b.bucket(BUCKET).key(KEY))).statusCode());
    }

    @Test void assembleInPartNumberOrderAndVerifyBytes() {
        int split = 5 * 1024 * 1024;
        byte[] original = new byte[split + 8192];
        new Random(42).nextBytes(original);
        String id = client.createMultipartUpload(b -> b.bucket(BUCKET).key(KEY)).uploadId();
        var tail = part(id, 2, Arrays.copyOfRange(original, split, original.length));
        var first = part(id, 1, Arrays.copyOf(original, split));
        client.completeMultipartUpload(b -> b.bucket(BUCKET).key(KEY).uploadId(id)
                .multipartUpload(m -> m.parts(first, tail)));
        assertArrayEquals(original, client.getObjectAsBytes(b -> b.bucket(BUCKET).key(KEY)).asByteArray());
        client.deleteObject(b -> b.bucket(BUCKET).key(KEY));
    }

    @Test void cancelIncompleteUpload() {
        String id = client.createMultipartUpload(b -> b.bucket(BUCKET).key(KEY)).uploadId();
        part(id, 1, new byte[1024]);
        client.abortMultipartUpload(b -> b.bucket(BUCKET).key(KEY).uploadId(id));
        assertTrue(client.listMultipartUploads(b -> b.bucket(BUCKET)).uploads().isEmpty());
        assertTrue(client.listObjectsV2(b -> b.bucket(BUCKET)).contents().isEmpty());
    }

    private CompletedPart part(String id, int number, byte[] bytes) {
        var response = client.uploadPart(b -> b.bucket(BUCKET).key(KEY).uploadId(id).partNumber(number),
                RequestBody.fromBytes(bytes));
        return CompletedPart.builder().partNumber(number).eTag(response.eTag()).build();
    }
}
