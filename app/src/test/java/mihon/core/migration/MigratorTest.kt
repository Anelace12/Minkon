package mihon.core.migration

import io.kotest.assertions.nondeterministic.eventually
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.newSingleThreadContext
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class MigratorTest {

    lateinit var migrationCompletedListener: MigrationCompletedListener
    lateinit var migrationContext: MigrationContext
    lateinit var migrationJobFactory: MigrationJobFactory
    lateinit var migrationStrategyFactory: MigrationStrategyFactory

    @BeforeEach
    fun initialize() {
        migrationContext = MigrationContext(false, 0)
        migrationJobFactory = spyk(MigrationJobFactory(migrationContext, CoroutineScope(Dispatchers.Main + Job())))
        migrationCompletedListener = spyk<MigrationCompletedListener>(block = {})
        migrationStrategyFactory = spyk(MigrationStrategyFactory(migrationJobFactory, migrationCompletedListener))
    }

    @Test
    fun initialVersion() = runBlocking {
        val strategy = migrationStrategyFactory.create(0, 1)
        assertInstanceOf(InitialMigrationStrategy::class.java, strategy)

        val migrations = slot<List<Migration>>()
        val execute = strategy(listOf(Migration.of(Migration.ALWAYS) { true }, Migration.of(2f) { false }))

        execute.await()

        verify { migrationJobFactory.create(capture(migrations)) }
        assertEquals(1, migrations.captured.size)
        eventually(2.seconds) { verify { migrationCompletedListener() } }
    }

    @Test
    fun sameVersion() = runBlocking {
        val strategy = migrationStrategyFactory.create(1, 1)
        assertInstanceOf(NoopMigrationStrategy::class.java, strategy)

        val execute = strategy(listOf(Migration.of(Migration.ALWAYS) { true }, Migration.of(2f) { false }))

        val result = execute.await()
        assertFalse(result)

        verify(exactly = 0) { migrationJobFactory.create(any()) }
    }

    @Test
    fun sameOrOlderBuildDoesNotConstructMigrations() {
        for (old in listOf(28, 29)) {
            Migrator.initialize(
                old = old,
                new = 28,
                migrations = { error("A no-op must not construct migration classes") },
                onMigrationComplete = { error("A no-op must not update the stored version") },
            )
            assertFalse(Migrator.awaitAndRelease())
        }
    }

    @Test
    fun firstInstallAndUpgradeStillRunTheSelectedMigrationsOnce() {
        for (old in listOf(0, 27)) {
            val executed = mutableListOf<Float>()
            val completed = kotlinx.coroutines.CompletableDeferred<Unit>()
            var loaded = 0
            Migrator.initialize(
                old = old,
                new = 28,
                migrations = {
                    loaded++
                    listOf(27f, 28f, 29f, Migration.ALWAYS).map { version ->
                        Migration.of(version) {
                            executed.add(version)
                            true
                        }
                    }
                },
                onMigrationComplete = { completed.complete(Unit) },
            )
            assertTrue(Migrator.awaitAndRelease())
            runBlocking { kotlinx.coroutines.withTimeout(2_000) { completed.await() } }
            assertEquals(1, loaded)
            assertEquals(if (old == 0) listOf(Migration.ALWAYS) else listOf(Migration.ALWAYS, 28f), executed)
        }
    }

    @Test
    fun noMigrations() = runBlocking {
        val strategy = migrationStrategyFactory.create(1, 2)
        assertInstanceOf(VersionRangeMigrationStrategy::class.java, strategy)

        val execute = strategy(emptyList())

        val result = execute.await()
        assertFalse(result)

        verify(exactly = 0) { migrationJobFactory.create(any()) }
    }

    @Test
    fun smallMigration() = runBlocking {
        val strategy = migrationStrategyFactory.create(1, 2)
        assertInstanceOf(VersionRangeMigrationStrategy::class.java, strategy)

        val migrations = slot<List<Migration>>()
        val execute = strategy(listOf(Migration.of(Migration.ALWAYS) { true }, Migration.of(2f) { true }))

        execute.await()

        verify { migrationJobFactory.create(capture(migrations)) }
        assertEquals(2, migrations.captured.size)
        eventually(2.seconds) { verify { migrationCompletedListener() } }
    }

    @Test
    fun largeMigration() = runBlocking {
        val input = listOf(
            Migration.of(Migration.ALWAYS) { true },
            Migration.of(2f) { true },
            Migration.of(3f) { true },
            Migration.of(4f) { true },
            Migration.of(5f) { true },
            Migration.of(6f) { true },
            Migration.of(7f) { true },
            Migration.of(8f) { true },
            Migration.of(9f) { true },
            Migration.of(10f) { true },
        )

        val strategy = migrationStrategyFactory.create(1, 10)
        assertInstanceOf(VersionRangeMigrationStrategy::class.java, strategy)

        val migrations = slot<List<Migration>>()
        val execute = strategy(input)

        execute.await()

        verify { migrationJobFactory.create(capture(migrations)) }
        assertEquals(10, migrations.captured.size)
        eventually(2.seconds) { verify { migrationCompletedListener() } }
    }

    @Test
    fun withinRangeMigration() = runBlocking {
        val strategy = migrationStrategyFactory.create(1, 2)
        assertInstanceOf(VersionRangeMigrationStrategy::class.java, strategy)

        val migrations = slot<List<Migration>>()
        val execute = strategy(
            listOf(
                Migration.of(Migration.ALWAYS) { true },
                Migration.of(2f) { true },
                Migration.of(3f) { false },
            ),
        )

        execute.await()

        verify { migrationJobFactory.create(capture(migrations)) }
        assertEquals(2, migrations.captured.size)
        eventually(2.seconds) { verify { migrationCompletedListener() } }
    }

    companion object {

        @OptIn(DelicateCoroutinesApi::class)
        val mainThreadSurrogate = newSingleThreadContext("UI thread")

        @BeforeAll
        @JvmStatic
        fun setUp() {
            Dispatchers.setMain(mainThreadSurrogate)
        }

        @AfterAll
        @JvmStatic
        fun tearDown() {
            Dispatchers.resetMain() // reset the main dispatcher to the original Main dispatcher
            mainThreadSurrogate.close()
        }
    }
}
