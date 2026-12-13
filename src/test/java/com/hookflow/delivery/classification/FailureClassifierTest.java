package com.hookflow.delivery.classification;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class FailureClassifierTest {

    private final FailureClassifier classifier = new FailureClassifier();

    @Test
    void classifiesHttpStatusesAccurately() {
        FailureClassification ok200 = classifier.classifyHttpStatus(200);
        assertThat(ok200.isSuccess()).isTrue();
        assertThat(ok200.category()).isEqualTo(FailureCategory.SUCCESS);
        assertThat(ok200.retryable()).isFalse();

        FailureClassification bad400 = classifier.classifyHttpStatus(400);
        assertThat(bad400.category()).isEqualTo(FailureCategory.PERMANENT_HTTP);
        assertThat(bad400.retryable()).isFalse();

        FailureClassification rateLimit429 = classifier.classifyHttpStatus(429);
        assertThat(rateLimit429.category()).isEqualTo(FailureCategory.TRANSIENT_HTTP);
        assertThat(rateLimit429.retryable()).isTrue();

        FailureClassification err500 = classifier.classifyHttpStatus(500);
        assertThat(err500.category()).isEqualTo(FailureCategory.TRANSIENT_HTTP);
        assertThat(err500.retryable()).isTrue();

        FailureClassification err503 = classifier.classifyHttpStatus(503);
        assertThat(err503.category()).isEqualTo(FailureCategory.TRANSIENT_HTTP);
        assertThat(err503.retryable()).isTrue();
    }

    @Test
    void classifiesTimeoutsAsRetryableAndInvalidDestinationAsPermanent() {
        FailureClassification timeout = classifier.classifyException(new HttpTimeoutException("timed out"));
        assertThat(timeout.category()).isEqualTo(FailureCategory.NETWORK_TRANSIENT);
        assertThat(timeout.retryable()).isTrue();

        FailureClassification connect = classifier.classifyException(new ConnectException("refused"));
        assertThat(connect.category()).isEqualTo(FailureCategory.NETWORK_TRANSIENT);
        assertThat(connect.retryable()).isTrue();

        FailureClassification badUri = classifier.classifyException(new IllegalArgumentException("bad uri"));
        assertThat(badUri.category()).isEqualTo(FailureCategory.INVALID_DESTINATION);
        assertThat(badUri.retryable()).isFalse();

        FailureClassification unknownHost = classifier.classifyException(new UnknownHostException("no.such.host"));
        assertThat(unknownHost.category()).isEqualTo(FailureCategory.INVALID_DESTINATION);
        assertThat(unknownHost.retryable()).isFalse();

        FailureClassification sslError = classifier.classifyException(new SSLHandshakeException("bad cert"));
        assertThat(sslError.category()).isEqualTo(FailureCategory.INVALID_DESTINATION);
        assertThat(sslError.retryable()).isFalse();
    }

    @Test
    void respectsCustomConfigurableRules() {
        FailureClassificationProperties customProps = new FailureClassificationProperties(
                Set.of(429, 418),
                Set.of(500), // explicitly treat 500 as permanent in custom config
                true,
                false,
                false, // treat DNS UnknownHostException as transient if desired
                false
        );
        FailureClassifier custom = new FailureClassifier(customProps);

        assertThat(custom.classifyHttpStatus(500).retryable()).isFalse();
        assertThat(custom.classifyHttpStatus(418).retryable()).isTrue();
        assertThat(custom.classifyHttpStatus(302).retryable()).isTrue();
        assertThat(custom.classifyException(new UnknownHostException("dns blip")).retryable()).isTrue();
        assertThat(custom.classifyException(new IOException("reset")).retryable()).isTrue();
    }

    @Test
    void bindsClassificationPropertiesFromConfiguration() {
        new ApplicationContextRunner()
                .withUserConfiguration(PropsConfig.class)
                .withPropertyValues(
                        "hookflow.delivery.classification.retryable-status-codes=408,429,503",
                        "hookflow.delivery.classification.permanent-status-codes=400,404",
                        "hookflow.delivery.classification.retry-all-5xx=false",
                        "hookflow.delivery.classification.treat-redirects-as-permanent=true",
                        "hookflow.delivery.classification.treat-unknown-host-as-permanent=true",
                        "hookflow.delivery.classification.treat-ssl-errors-as-permanent=false"
                )
                .run(context -> {
                    FailureClassificationProperties props =
                            context.getBean(FailureClassificationProperties.class);
                    assertThat(props.retryableStatusCodes()).containsExactlyInAnyOrder(408, 429, 503);
                    assertThat(props.permanentStatusCodes()).containsExactlyInAnyOrder(400, 404);
                    assertThat(props.retryAll5xx()).isFalse();
                    assertThat(props.treatSslErrorsAsPermanent()).isFalse();
                });
    }

    @EnableConfigurationProperties(FailureClassificationProperties.class)
    static class PropsConfig {}
}
