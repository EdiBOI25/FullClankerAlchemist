package fullclanker.alchemist.config;

import fullclanker.alchemist.AlchemistApplication;
import fullclanker.alchemist.domain.model.Item;
import fullclanker.alchemist.domain.port.out.ItemRepository;
import fullclanker.alchemist.domain.port.out.RecipeRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/** Starts the app on a DB file in the previous schema and checks that ddl-auto=update upgrades it. */
class SchemaUpgradeTest {

	@TempDir
	Path temporaryDirectory;

	@Test
	void rowsFromBeforeDiscoverersWereRecordedGetNoDiscoverer() throws SQLException {
		String url = "jdbc:sqlite:" + temporaryDirectory.resolve("previous.db") + "?foreign_keys=true";
		createPreviousSchema(url);

		try (ConfigurableApplicationContext upgraded = SpringApplication.run(AlchemistApplication.class,
				"--spring.datasource.url=" + url,
				"--spring.main.web-application-type=none")) {
			assertThat(upgraded.getBean(ItemRepository.class).findAll())
					.allSatisfy(item -> assertThat(item.getDiscoveredBy()).isNull())
					.extracting(Item::getName)
					.contains("fire", "water", "steam");
			assertThat(upgraded.getBean(RecipeRepository.class).findAll())
					.singleElement()
					.satisfies(recipe -> {
						assertThat(recipe.getResult().getName()).isEqualTo("steam");
						assertThat(recipe.getDiscoveredBy()).isNull();
					});
		}
	}

	/** The tables as Hibernate created them before discovered_by existed, with a combined item and its recipe. */
	private static void createPreviousSchema(String url) throws SQLException {
		try (Connection connection = DriverManager.getConnection(url); Statement sql = connection.createStatement()) {
			sql.execute("create table item (id integer, emoji varchar(255), icon_url varchar(255), "
					+ "name varchar(255) not null unique COLLATE NOCASE, primary key (id))");
			sql.execute("create table tag (id integer, name varchar(255) not null unique "
					+ "check ((name = lower(name))), primary key (id))");
			sql.execute("create table item_tag (item_id bigint not null REFERENCES item (id), "
					+ "tag_id bigint not null REFERENCES tag (id), primary key (item_id, tag_id))");
			sql.execute("create table recipe (id integer, item_a_id bigint not null REFERENCES item (id), "
					+ "item_b_id bigint not null REFERENCES item (id), result_id bigint not null REFERENCES item (id), "
					+ "primary key (id), unique (item_a_id, item_b_id), check (item_a_id <= item_b_id))");
			sql.execute("create table user (id integer, password varchar(60) not null check ((length(password) = 60)), "
					+ "role varchar(255) not null check ((role in ('USER','ADMIN'))), username varchar(255) not null unique "
					+ "check ((length(username) between 3 and 30 and username not glob '*[^a-zA-Z0-9_-]*')) COLLATE NOCASE, "
					+ "primary key (id))");
			sql.execute("create table user_item (user_id bigint not null REFERENCES user (id), "
					+ "item_id bigint not null REFERENCES item (id), primary key (user_id, item_id))");

			sql.execute("insert into item (id, name, emoji) values (1, 'fire', '🔥'), (2, 'water', '💧'), (3, 'steam', '🌫️')");
			sql.execute("insert into recipe (item_a_id, item_b_id, result_id) values (1, 2, 3)");
			sql.execute("insert into user (id, username, password, role) values (1, 'veteran', '" + "h".repeat(60) + "', 'USER')");
			sql.execute("insert into user_item (user_id, item_id) values (1, 1), (1, 2), (1, 3)");
		}
	}

}
