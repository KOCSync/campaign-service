package com.coreflows.campaign.api.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Converter MVC được thay bằng bản chặt; converter/ObjectMapper gốc (dùng chung với RestClient) không đổi. */
class StrictJsonMvcConfigTest {

    record Body(String name, Integer count) {}

    @Test
    void thay_converter_json_bang_ban_chat_va_giu_nguyen_ban_goc() throws Exception {
        ObjectMapper shared = new ObjectMapper();
        MappingJackson2HttpMessageConverter original = new MappingJackson2HttpMessageConverter(shared);
        StringHttpMessageConverter text = new StringHttpMessageConverter();
        List<HttpMessageConverter<?>> converters = new ArrayList<>(List.of(text, original));

        new StrictJsonMvcConfig().extendMessageConverters(converters);

        assertThat(converters.get(0)).isSameAs(text);
        MappingJackson2HttpMessageConverter strict = (MappingJackson2HttpMessageConverter) converters.get(1);
        assertThat(strict).isNotSameAs(original);
        assertThat(strict.getSupportedMediaTypes()).isEqualTo(original.getSupportedMediaTypes());
        ObjectMapper m = strict.getObjectMapper();
        assertThatThrownBy(() -> m.readValue("{\"name\":123}", Body.class)).isInstanceOf(InvalidFormatException.class);
        assertThatThrownBy(() -> m.readValue("{\"name\":1.5}", Body.class)).isInstanceOf(InvalidFormatException.class);
        assertThatThrownBy(() -> m.readValue("{\"name\":true}", Body.class)).isInstanceOf(InvalidFormatException.class);
        assertThat(m.readValue("{\"name\":\"123\",\"count\":\"4\"}", Body.class)).isEqualTo(new Body("123", 4));

        // Bản gốc vẫn lenient như cũ (không bị mutate).
        assertThat(original.getObjectMapper()).isSameAs(shared);
        assertThat(shared.readValue("{\"name\":123}", Body.class).name()).isEqualTo("123");
    }
}
