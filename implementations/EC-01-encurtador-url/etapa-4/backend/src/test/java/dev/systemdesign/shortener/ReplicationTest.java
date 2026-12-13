package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/**
 * Primário + réplica por streaming replication + backup, com os mesmos scripts do
 * docker-compose.yml (pasta {@code postgres/} da etapa). Sem Spring: o que se testa é o Postgres.
 *
 * <p>RNF-02: o mapeamento código→URL sobrevive à perda do primário (está na réplica) e a um erro
 * que a réplica copiaria (está no backup).
 */
class ReplicationTest {

    static final DockerImageName POSTGRES = DockerImageName.parse("postgres:18");
    static final Path SCRIPTS = Path.of("..", "postgres");

    static Network network = Network.newNetwork();

    static GenericContainer<?> primary = new GenericContainer<>(POSTGRES)
            .withNetwork(network)
            .withNetworkAliases("postgres")
            .withEnv("POSTGRES_DB", "shortener")
            .withEnv("POSTGRES_USER", "shortener")
            .withEnv("POSTGRES_PASSWORD", "shortener")
            .withEnv("REPLICATION_PASSWORD", "replicator")
            .withCopyFileToContainer(MountableFile.forHostPath(SCRIPTS.resolve("primary-init.sh")),
                    "/docker-entrypoint-initdb.d/10-replication.sh")
            .withExposedPorts(5432)
            // A imagem sobe o Postgres duas vezes: uma para rodar os scripts de init, outra para valer.
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*", 2)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    static GenericContainer<?> replica = new GenericContainer<>(POSTGRES)
            .withNetwork(network)
            .withEnv("PRIMARY_HOST", "postgres")
            .withEnv("PGUSER", "replicator")
            .withEnv("PGPASSWORD", "replicator")
            .withEnv("REPLICA_SLOT", "replica1")
            .withCopyFileToContainer(MountableFile.forHostPath(SCRIPTS.resolve("replica-entrypoint.sh")),
                    "/scripts/replica-entrypoint.sh")
            .withCopyFileToContainer(MountableFile.forHostPath(SCRIPTS.resolve("backup.sh")), "/scripts/backup.sh")
            .withCreateContainerCmdModifier(cmd -> cmd.withUser("postgres")
                    .withEntrypoint("sh", "/scripts/replica-entrypoint.sh"))
            .withExposedPorts(5432)
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept read-only connections.*", 1)
                    .withStartupTimeout(Duration.ofSeconds(60)));

    @BeforeAll
    static void start() throws SQLException {
        primary.start();
        replica.start();
        try (var c = connect(primary)) {
            // A mesma tabela da migration V1 (aqui sem Flyway).
            c.createStatement().execute("""
                    CREATE TABLE links (
                        code       VARCHAR(7)  PRIMARY KEY,
                        long_url   TEXT        NOT NULL,
                        created_at TIMESTAMPTZ NOT NULL DEFAULT now())
                    """);
        }
    }

    @AfterAll
    static void stop() {
        replica.stop();
        primary.stop();
        network.close();
    }

    @Test
    void primaryStreamsToTheReplica() throws SQLException {
        try (var c = connect(primary);
                ResultSet rs = c.createStatement().executeQuery(
                        "SELECT state, sync_state FROM pg_stat_replication WHERE application_name = 'replica1'")) {
            assertThat(rs.next()).as("a réplica conectada ao primário").isTrue();
            assertThat(rs.getString("state")).isEqualTo("streaming");
            assertThat(rs.getString("sync_state")).isEqualTo("async"); // padrão do compose
        }
    }

    @Test
    void aLinkWrittenToThePrimaryShowsUpOnTheReplica() throws Exception {
        String code = randomCode();
        insert(code, "https://example.com/replicated");

        // Assíncrona: o commit no primário não espera a réplica, então ela pode estar alguns
        // milissegundos atrás. Por isso o app não lê da réplica (ver NOTES).
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        String found = null;
        while (found == null && System.nanoTime() < deadline) {
            found = longUrl(replica, code);
            if (found == null) {
                Thread.sleep(20);
            }
        }
        assertThat(found).isEqualTo("https://example.com/replicated");
    }

    @Test
    void theReplicaIsReadOnly() throws SQLException {
        try (var c = connect(replica)) {
            assertThatThrownBy(() -> c.createStatement()
                    .execute("CREATE TABLE nope (x int)"))
                    .hasMessageContaining("read-only");
        }
    }

    // O backup sai da réplica e restaura num banco novo, com os links dentro.
    @Test
    void aBackupTakenFromTheReplicaRestoresTheLinks() throws Exception {
        String code = randomCode();
        insert(code, "https://example.com/backed-up");
        waitUntilReplicated(code);

        ExecResult backup = replica.execInContainer("sh", "-c", """
                mkdir -p /tmp/backups && \
                BACKUP_DIR=/tmp/backups PGHOST=localhost PGUSER=shortener PGPASSWORD=shortener \
                PGDATABASE=shortener sh /scripts/backup.sh --once && ls /tmp/backups""");
        assertThat(backup.getExitCode()).as(backup.getStderr()).isZero();
        String file = backup.getStdout().lines().filter(l -> l.endsWith(".dump")).findFirst().orElseThrow();

        // Restaura no primário, num banco novo: o "servidor novo" depois de um desastre.
        replica.copyFileFromContainer("/tmp/backups/" + file, in -> {
            primary.copyFileToContainer(MountableFile.forHostPath(saveTemp(in)), "/tmp/restore.dump");
            return null;
        });
        ExecResult restore = primary.execInContainer("sh", "-c", """
                createdb -U shortener restored && \
                pg_restore -U shortener -d restored /tmp/restore.dump && \
                psql -U shortener -d restored -Atc "SELECT long_url FROM links WHERE code = '%s'"
                """.formatted(code));
        assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();
        assertThat(restore.getStdout().strip()).isEqualTo("https://example.com/backed-up");
    }

    private static Path saveTemp(java.io.InputStream in) throws java.io.IOException {
        Path tmp = java.nio.file.Files.createTempFile("restore", ".dump");
        java.nio.file.Files.copy(in, tmp, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return tmp;
    }

    private void waitUntilReplicated(String code) throws Exception {
        for (int i = 0; i < 500 && longUrl(replica, code) == null; i++) {
            Thread.sleep(20);
        }
    }

    private static String randomCode() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 7);
    }

    private static void insert(String code, String url) throws SQLException {
        try (var c = connect(primary);
                var st = c.prepareStatement("INSERT INTO links (code, long_url) VALUES (?, ?)")) {
            st.setString(1, code);
            st.setString(2, url);
            st.executeUpdate();
        }
    }

    private static String longUrl(GenericContainer<?> db, String code) throws SQLException {
        try (var c = connect(db); var st = c.prepareStatement("SELECT long_url FROM links WHERE code = ?")) {
            st.setString(1, code);
            try (ResultSet rs = st.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private static Connection connect(GenericContainer<?> db) throws SQLException {
        return DriverManager.getConnection(
                "jdbc:postgresql://" + db.getHost() + ":" + db.getMappedPort(5432) + "/shortener",
                "shortener", "shortener");
    }
}
