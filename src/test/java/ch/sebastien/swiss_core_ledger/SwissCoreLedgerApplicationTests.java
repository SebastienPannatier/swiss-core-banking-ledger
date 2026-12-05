package ch.sebastien.swiss_core_ledger;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
class SwissCoreLedgerApplicationTests {

	@Test
	void contextLoads() {
	}

}
