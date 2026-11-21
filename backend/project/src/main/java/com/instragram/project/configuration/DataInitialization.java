package com.instragram.project.configuration;

import com.instragram.project.model.AppUser;
import com.instragram.project.repository.AppUserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

// Seeds three demo accounts whose password is their username. Dev only: run
// with SPRING_PROFILES_ACTIVE=dev (or --spring.profiles.active=dev) to get them
// on a fresh database. Never active by default, so no other environment gets
// guessable logins.
@Component
@Profile("dev")
public class DataInitialization implements CommandLineRunner {

	private final AppUserRepository appUserRepository;
	private final PasswordEncoder encoder;

	public DataInitialization(AppUserRepository appUserRepository, PasswordEncoder encoder) {
		this.appUserRepository = appUserRepository;
		this.encoder = encoder;
	}

	@Override
	public void run(String... args) throws Exception {

		if (!appUserRepository.existsByUsername("admin123") && !appUserRepository.existsByUsername("admin456")
		      && !appUserRepository.existsByUsername("admin789")) {
			AppUser user = new AppUser();
			user.setUsername("admin123");
			user.setPassword(encoder.encode("admin123"));
			user.setEmail("admin@hotmail.com");
			appUserRepository.save(user);

			AppUser user2 = new AppUser();
			user2.setUsername("admin456");
			user2.setPassword(encoder.encode("admin456"));
			user2.setEmail("admin2@hotmail.com");
			appUserRepository.save(user2);

			AppUser user3 = new AppUser();
			user3.setUsername("admin789");
			user3.setPassword(encoder.encode("admin789"));
			user3.setEmail("admin3@hotmail.com");
			appUserRepository.save(user3);

			System.out.println("=== DEFAULT ADMIN USER CREATED ===");
			System.out.println("Username: admin123 , admin456 , admin789");
			System.out.println("Password: admin123 , admin456 , admin789");
			System.out.println("Please change this password after first login!");
			System.out.println("==================================");
		} else {
			System.out.println("=== USERS ALREADY EXISTS ===");
		}
	}
}