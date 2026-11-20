package com.instragram.project.configuration;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

	private final SortWhitelistInterceptor sortWhitelistInterceptor;

	public WebMvcConfig(SortWhitelistInterceptor sortWhitelistInterceptor) {
		this.sortWhitelistInterceptor = sortWhitelistInterceptor;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(sortWhitelistInterceptor);
	}
}
