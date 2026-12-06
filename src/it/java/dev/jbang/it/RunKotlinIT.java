package dev.jbang.it;

import static dev.jbang.it.CommandResultAssert.assertThat;

import org.junit.jupiter.api.Test;

public class RunKotlinIT extends BaseIT {

// 	Feature: run-kotlin

// Scenario: should not fail to run kotlin
// * command('jbang runkotlin.kt')
// * match out contains 'SUCCESS!'
// * match exit == 0
	@Test
	public void shouldRunKotlin() {
		assertThat(shell("jbang runkotlin.kt")).outContains("SUCCESS!").exitedWith(0);
	}

	// Kotlin scripts are not compiled by jbang but handed to Kotlin's script
	// runner; dash arguments must reach the script
	@Test
	public void shouldRunKotlinScript() {
		assertThat(shell("jbang kotlinscript.kts a -x")).outContains("KTS [\"a\",\"-x\"]").exitedWith(0);
	}

	@Test
	public void shouldRunMainKotlinScript() {
		assertThat(shell("jbang kotlinscript.main.kts a -x")).outContains("MAIN.KTS [\"a\",\"-x\"]")
			.exitedWith(0);
	}

}
