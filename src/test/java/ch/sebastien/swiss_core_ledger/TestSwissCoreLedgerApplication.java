package ch.sebastien.swiss_core_ledger;

import org.springframework.boot.SpringApplication;

public class TestSwissCoreLedgerApplication {

	public static void main(String[] args) {
		SpringApplication.from(SwissCoreLedgerApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
