package com.ticketera.recomendaciones.security;

import com.ticketera.recomendaciones.RecomendacionesApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.security.KeyPair;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Map;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class JwtPublicKeyConfigTest {
    private static final KeyPair RSA = TestKeys.generate("RSA", 2048);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(JwtPublicKeyConfig.class);

    @Test
    void cargaClavePemDeLaVariableDeEntornoSinRegistrarla(CapturedOutput output) {
        String pem = TestKeys.pem(RSA);
        runner.withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                new SystemEnvironmentPropertySource("jwt-test-env", Map.of("JWT_PUBLIC_KEY", pem))))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(RSAPublicKey.class)).isEqualTo(RSA.getPublic());
                });
        assertThat(output.getAll()).doesNotContain(pem);
        assertThat(output.getAll()).doesNotContain(
                Base64.getEncoder().encodeToString(RSA.getPublic().getEncoded()).substring(0, 32));
    }

    @Test
    void fallaElArranqueSiLaClaveFaltaEsInvalidaONoEsRsaDeAlMenos2048Bits(CapturedOutput output) {
        String secretMarker = "clave-invalida-no-registrar";
        assertRejected("");
        assertRejected(secretMarker);
        assertRejected(Base64.getEncoder().encodeToString(RSA.getPublic().getEncoded()));
        assertRejected(TestKeys.pem(TestKeys.generate("RSA", 1024)));
        assertRejected(TestKeys.pem(TestKeys.generate("EC", 256)));
        assertThat(output.getAll()).doesNotContain(secretMarker);
    }

    @Test
    void aplicacionCompletaNoIniciaConClaveAusenteOInvalida(CapturedOutput output) {
        String invalidKey = "clave-invalida-para-arranque";
        WebApplicationContextRunner application = new WebApplicationContextRunner()
                .withUserConfiguration(RecomendacionesApplication.class)
                .withPropertyValues("recommendations.http.sales.base-url=http://localhost:8083",
                        "recommendations.http.events.base-url=http://localhost:8082",
                        "service.token=token-de-prueba");
        for (String value : new String[]{"", invalidKey}) {
            application.withPropertyValues("jwt.public-key=" + value).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalStateException.class);
                assertThat(context.getStartupFailure()).rootCause()
                        .hasMessageContaining("JWT_PUBLIC_KEY");
            });
        }
        assertThat(output.getAll()).doesNotContain(invalidKey);
    }

    private void assertRejected(String pem) {
        runner.withPropertyValues("jwt.public-key=" + pem).run(context ->
                assertThat(context).hasFailed());
    }
}
