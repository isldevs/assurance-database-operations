package com.company.assurance.dbops.common.config;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.module.SimpleModule;

@Configuration(proxyBeanMethods = false)
public class JacksonTimeZoneConfig {

    private static final ZoneId API_ZONE = ZoneId.of("Asia/Phnom_Penh");

    @Bean
    JsonMapperBuilderCustomizer timeZoneCustomizer() {
        return builder -> {
            SimpleModule module = new SimpleModule();

            module.addSerializer(
                    Instant.class,
                    new ValueSerializer<>() {

                        @Override
                        public void serialize(
                                Instant value, JsonGenerator gen, SerializationContext context) {

                            String formatted =
                                    value.atZone(API_ZONE)
                                            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);

                            gen.writeString(formatted);
                        }
                    });

            builder.addModule(module);
        };
    }
}
