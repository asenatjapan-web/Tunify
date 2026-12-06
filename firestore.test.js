const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_uid_1";
const BOB_UID = "bob_uid_2";
const CHARLIE_UID = "charlie_uid_3";
const ADMIN_UID = "admin_uid_99";
const ADMIN_EMAIL = "asenatjapan@gmail.com";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

function directoryDoc(uid, handle, code) {
  return {
    uid,
    displayName: `User ${uid}`,
    handle,
    inviteCode: code,
    avatarUrl: "https://example.com/avatar.jpg",
    shareListeningStatus: true,
    nowPlayingTitle: "Tamally Maak",
    nowPlayingArtist: "Amr Diab",
    playingNow: true,
    updatedAt: new Date(Date.now() - 1000),
  };
}

test("Unauthenticated requests are denied across all collections", async () => {
  const unauth = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauth.collection("user_directory").doc(ALICE_UID).get());
  await assertFails(unauth.collection("friend_requests").limit(10).get());
  await assertFails(unauth.collection("friendships").limit(10).get());
  await assertFails(unauth.collection("app_config").doc("release").get());
  await assertFails(unauth.collection("broadcasts").limit(10).get());
});

test("User private profile remains owner-only (no PII leak)", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(ALICE_UID).set({
      id: ALICE_UID,
      displayName: "Alice",
      email: "alice@example.com",
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
});

test("Public user directory supports owner writes, bounded queries, and blocks cross-user writes & unbounded scans", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_UID).set(directoryDoc(ALICE_UID, "alice.tunify", "TUN-ALICE1"))
  );
  // Bob cannot overwrite Alice's directory entry
  await assertFails(
    bobDb.collection("user_directory").doc(ALICE_UID).set(directoryDoc(ALICE_UID, "hijack", "TUN-HACK11"))
  );
  // Ghost field rejected
  await assertFails(
    bobDb.collection("user_directory").doc(BOB_UID).set({
      ...directoryDoc(BOB_UID, "bob.tunify", "TUN-BOB002"),
      isAdmin: true,
    })
  );
  // Future timestamp rejected
  await assertFails(
    bobDb.collection("user_directory").doc(BOB_UID).set({
      ...directoryDoc(BOB_UID, "bob.tunify", "TUN-BOB002"),
      updatedAt: new Date(Date.now() + 120000),
    })
  );

  // Bounded handle query succeeds, unbounded scan rejected
  await assertSucceeds(
    bobDb.collection("user_directory").where("handle", "==", "alice.tunify").limit(10).get()
  );
  await assertFails(bobDb.collection("user_directory").get());
  await assertFails(bobDb.collection("user_directory").limit(50).get());

  // Owner partial playback update succeeds
  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_UID).update({
      nowPlayingTitle: "Nour El Ein",
      nowPlayingArtist: "Amr Diab",
      playingNow: false,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Friend request lifecycle & atomic friendship creation enforce security invariants", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();

  // Seed directory profiles
  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_UID).set(directoryDoc(ALICE_UID, "alice1", "TUN-ALICE1"))
  );
  await assertSucceeds(
    bobDb.collection("user_directory").doc(BOB_UID).set(directoryDoc(BOB_UID, "bob2", "TUN-BOB002"))
  );

  const reqId = `${ALICE_UID}_${BOB_UID}`;
  const now = new Date(Date.now() - 1000);

  // Alice sends friend request to Bob
  await assertSucceeds(
    aliceDb.collection("friend_requests").doc(reqId).set({
      fromUid: ALICE_UID,
      toUid: BOB_UID,
      fromName: "Alice",
      fromHandle: "alice1",
      fromAvatar: "",
      toName: "Bob",
      toHandle: "bob2",
      toAvatar: "",
      status: "pending",
      createdAt: now,
      updatedAt: now,
    })
  );

  // Charlie cannot read or accept Alice->Bob request
  await assertFails(charlieDb.collection("friend_requests").doc(reqId).get());
  await assertFails(
    charlieDb.collection("friend_requests").doc(reqId).update({
      status: "accepted",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Alice cannot self-accept her outgoing request
  await assertFails(
    aliceDb.collection("friend_requests").doc(reqId).update({
      status: "accepted",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob cannot forge a friendship directly without accepting the request
  const pairId = `${ALICE_UID}_${BOB_UID}`;
  await assertFails(
    bobDb.collection("friendships").doc(pairId).set({
      memberUids: [ALICE_UID, BOB_UID],
      createdByUid: BOB_UID,
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Bob accepts the request and creates the friendship atomically in a batch
  const acceptBatch = bobDb.batch();
  acceptBatch.update(bobDb.collection("friend_requests").doc(reqId), {
    status: "accepted",
    updatedAt: new Date(Date.now() - 500),
  });
  acceptBatch.set(bobDb.collection("friendships").doc(pairId), {
    memberUids: [ALICE_UID, BOB_UID],
    createdByUid: BOB_UID,
    createdAt: new Date(Date.now() - 500),
    updatedAt: new Date(Date.now() - 500),
  });
  await assertSucceeds(acceptBatch.commit());

  // Filtered queries succeed; unfiltered list fails
  await assertSucceeds(
    aliceDb.collection("friendships").where("memberUids", "array-contains", ALICE_UID).get()
  );
  await assertSucceeds(
    bobDb.collection("friend_requests").where("toUid", "==", BOB_UID).get()
  );
  await assertFails(charlieDb.collection("friendships").get());
  await assertFails(charlieDb.collection("friend_requests").get());

  // Friend removal works for participant, blocked for outsider
  await assertFails(charlieDb.collection("friendships").doc(pairId).delete());
  await assertSucceeds(aliceDb.collection("friendships").doc(pairId).delete());
});

test("Admin release config & broadcasts block non-admins and unverified email spoofs", async () => {
  const regularDb = testEnv.authenticatedContext(BOB_UID, {
    email: "bob@example.com",
    email_verified: true,
  }).firestore();

  const spoofedAdminDb = testEnv.authenticatedContext("spoof_1", {
    email: ADMIN_EMAIL,
    email_verified: false,
  }).firestore();

  const realAdminDb = testEnv.authenticatedContext(ADMIN_UID, {
    email: ADMIN_EMAIL,
    email_verified: true,
  }).firestore();

  const releasePayload = {
    latestVersion: "2.5.0",
    latestVersionCode: 2,
    changelogAr: "تحديث جديد مع الأصدقاء والتنبيهات",
    changelogEn: "New Friends & Update Alerts release",
    apkDownloadUrl: "https://github.com/example/tunify/releases/download/v2.5.0/tunify.apk",
    storeUrl: "https://play.google.com/store/apps/details?id=com.mymusic.app",
    githubRepo: "example/tunify",
    forceUpdate: false,
    updatedByUid: ADMIN_UID,
    updatedAt: new Date(Date.now() - 1000),
  };

  // Non-admin & unverified email spoof rejected
  await assertFails(
    regularDb.collection("app_config").doc("release").set({ ...releasePayload, updatedByUid: BOB_UID })
  );
  await assertFails(
    spoofedAdminDb.collection("app_config").doc("release").set({ ...releasePayload, updatedByUid: "spoof_1" })
  );

  // Verified admin succeeds
  await assertSucceeds(realAdminDb.collection("app_config").doc("release").set(releasePayload));
  await assertSucceeds(regularDb.collection("app_config").doc("release").get());

  // Broadcasts
  const broadcastPayload = {
    title: "Tunify v2.5.0",
    body: "Friends live listening is now live!",
    priority: "update",
    actionUrl: "https://github.com/example/tunify/releases",
    versionTag: "2.5.0",
    authorUid: ADMIN_UID,
    authorName: "Admin",
    createdAt: new Date(Date.now() - 1000),
  };

  await assertFails(
    regularDb.collection("broadcasts").doc("b_1").set({ ...broadcastPayload, authorUid: BOB_UID })
  );
  await assertFails(
    spoofedAdminDb.collection("broadcasts").doc("b_1").set({ ...broadcastPayload, authorUid: "spoof_1" })
  );
  await assertSucceeds(realAdminDb.collection("broadcasts").doc("b_1").set(broadcastPayload));

  // Regular user can query bounded broadcasts
  await assertSucceeds(
    regularDb.collection("broadcasts").orderBy("createdAt", "desc").limit(30).get()
  );
  await assertFails(regularDb.collection("broadcasts").get());
  await assertFails(regularDb.collection("broadcasts").doc("b_1").delete());

  // Users cannot self-promote in admins collection
  await assertFails(
    regularDb.collection("admins").doc(BOB_UID).set({ enabled: true })
  );
});
