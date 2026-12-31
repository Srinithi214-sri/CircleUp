package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.example.circleup.model.GroupRole;
import com.example.circleup.model.Groups;
import com.example.circleup.repository.GroupRepository;
import com.example.circleup.service.GroupService;

//Changes to one group at the very same moment. Whatever wins, there must be exactly one owner afterwards.
class ConcurrentChangesTest extends IntegrationTest {

	@Autowired
	private GroupService groupService;

	@Autowired
	private GroupRepository groupRepository;

	@Autowired
	private JdbcTemplate jdbc;

	private final UUID owner = UUID.randomUUID();
	private final UUID anna = UUID.randomUUID();
	private final UUID ben = UUID.randomUUID();
	private UUID groupId;

	@BeforeEach
	void aGroupOfThree() {
		Groups group = new Groups();
		group.setGroupName("Hikers");
		group.setCreatedAt(LocalDate.now());
		group.addMember(owner, "Owner", GroupRole.OWNER);
		group.addMember(anna, "Anna", GroupRole.MEMBER);
		group.addMember(ben, "Ben", GroupRole.MEMBER);
		groupId = groupRepository.save(group).getGroupId();
	}

	@RepeatedTest(10)
	void twoHandoversLeaveOneOwner() throws Exception {
		int done = atTheSameTime(
				() -> groupService.changeOwner(groupId, owner, anna),
				() -> groupService.changeOwner(groupId, owner, ben));

		//The second one is no longer the owner, so it is refused
		assertThat(done).isEqualTo(1);
		assertThat(owners()).isEqualTo(1);
	}

	@RepeatedTest(10)
	void leavingWhileBecomingTheOwnerLeavesOneOwner() throws Exception {
		int done = atTheSameTime(
				() -> groupService.changeOwner(groupId, owner, anna),
				() -> {
					groupService.removeMember(groupId, anna, anna);
					return null;
				});

		assertThat(done).isEqualTo(1);
		assertThat(owners()).isEqualTo(1);
	}

	@Test
	void theDatabaseItselfRefusesASecondOwner() {
		assertThatThrownBy(() -> jdbc.update(
				"update group_memberships set role = 'OWNER' where group_id = ? and user_id = ?", groupId, anna))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	private int owners() {
		return jdbc.queryForObject("select count(*) from group_memberships where group_id = ? and role = 'OWNER'",
				Integer.class, groupId);
	}

	//How many of the actions succeeded
	private static int atTheSameTime(Callable<?>... actions) throws Exception {
		CyclicBarrier together = new CyclicBarrier(actions.length);
		List<Future<Boolean>> results = new ArrayList<>();
		try (ExecutorService pool = Executors.newFixedThreadPool(actions.length)) {
			for (Callable<?> action : actions) {
				results.add(pool.submit(() -> {
					together.await();
					try {
						action.call();
						return true;
					} catch (org.springframework.web.server.ResponseStatusException refused) {
						return false;
					}
				}));
			}
		}
		int succeeded = 0;
		for (Future<Boolean> result : results) {
			if (result.get()) {
				succeeded++;
			}
		}
		return succeeded;
	}
}
