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
const ADMIN_EMAIL = "malekgamingyhflow123456789@gmail.com";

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
    emailMasked: `${uid.slice(0, 2)}***@gmail.com`,
    shareListeningStatus: true,
    nowPlayingTitle: "Tamally Maak",
    nowPlayingArtist: "Amr Diab",
    playingNow: true,
    lastActive: new Date(Date.now() - 1000),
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

  // Bounded community & handle queries succeed; unbounded scan or >50 limit rejected
  await assertSucceeds(
    bobDb.collection("user_directory").where("handle", "==", "alice.tunify").limit(10).get()
  );
  await assertSucceeds(
    bobDb.collection("user_directory").orderBy("updatedAt", "desc").limit(50).get()
  );
  await assertFails(bobDb.collection("user_directory").get());
  await assertFails(bobDb.collection("user_directory").limit(51).get());

  // Owner partial playback update succeeds
  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_UID).update({
      nowPlayingTitle: "Nour El Ein",
      nowPlayingArtist: "Amr Diab",
      playingNow: false,
      lastActive: new Date(Date.now() - 500),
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

  // Outsider Charlie cannot forge a friendship between Alice and Bob, nor spoof createdByUid
  const pairId = `${ALICE_UID}_${BOB_UID}`;
  await assertFails(
    charlieDb.collection("friendships").doc(pairId).set({
      memberUids: [ALICE_UID, BOB_UID],
      createdByUid: CHARLIE_UID,
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    bobDb.collection("friendships").doc(pairId).set({
      memberUids: [ALICE_UID, BOB_UID],
      createdByUid: ALICE_UID,
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // One-tap direct friend add succeeds when creator is a registered member adding another registered member
  await assertSucceeds(
    bobDb.collection("friendships").doc(pairId).set({
      memberUids: [ALICE_UID, BOB_UID],
      createdByUid: BOB_UID,
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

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

  // Verified admin succeeds, can deactivate with isActive: false, and delete/recreate
  await assertSucceeds(realAdminDb.collection("app_config").doc("release").set({ ...releasePayload, isActive: true }));
  await assertSucceeds(regularDb.collection("app_config").doc("release").get());
  await assertSucceeds(
    realAdminDb.collection("app_config").doc("release").update({
      isActive: false,
      updatedByUid: ADMIN_UID,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(regularDb.collection("app_config").doc("release").delete());
  await assertSucceeds(realAdminDb.collection("app_config").doc("release").delete());
  await assertSucceeds(realAdminDb.collection("app_config").doc("release").set({ ...releasePayload, isActive: true }));

  // Broadcasts
  const broadcastPayload = {
    title: "Tunify v2.5.0",
    message: "Friends live listening is now live!",
    body: "Friends live listening is now live!",
    active: true,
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

  // Message-only broadcast payload without legacy body also succeeds (even with mixed-case admin email), empty body+message rejected
  const mixedCaseAdminDb = testEnv.authenticatedContext("admin_uid_mixed", {
    email: "MalekGamingYhFlow123456789@gmail.com",
    email_verified: true,
  }).firestore();
  await assertSucceeds(
    mixedCaseAdminDb.collection("broadcasts").doc("b_2").set({
      title: "Maintenance Notice",
      message: "Quick backend upgrade completed.",
      active: true,
      priority: "important",
      authorUid: "admin_uid_mixed",
      authorName: "Admin",
      createdAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    realAdminDb.collection("broadcasts").doc("b_empty").set({
      title: "Empty",
      message: "",
      body: "",
      priority: "normal",
      authorUid: ADMIN_UID,
      authorName: "Admin",
      createdAt: new Date(Date.now() - 500),
    })
  );

  // Regular user can query bounded broadcasts
  await assertSucceeds(
    regularDb.collection("broadcasts").orderBy("createdAt", "desc").limit(30).get()
  );
  await assertFails(regularDb.collection("broadcasts").get());
  await assertFails(regularDb.collection("broadcasts").doc("b_1").delete());
  await assertSucceeds(realAdminDb.collection("broadcasts").doc("b_1").delete());

  // Users cannot self-promote in admins collection or via users/{uid}.role
  await assertFails(
    regularDb.collection("admins").doc(BOB_UID).set({ enabled: true })
  );
  await assertFails(
    regularDb.collection("users").doc(BOB_UID).set({ id: BOB_UID, role: "admin" })
  );
  await assertSucceeds(
    regularDb.collection("users").doc(BOB_UID).set({ id: BOB_UID, displayName: "Bob" })
  );
  await assertFails(
    regularDb.collection("users").doc(BOB_UID).update({ role: "admin" })
  );

  // User with role === "admin" stored safely on users/{uid} can publish broadcasts
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(CHARLIE_UID).set({
      id: CHARLIE_UID,
      role: "admin",
    });
  });
  await assertSucceeds(
    testEnv.authenticatedContext(CHARLIE_UID).firestore().collection("broadcasts").doc("b_role_admin").set({
      title: "Role Admin Notice",
      message: "Published via users/{uid}.role == admin",
      active: true,
      priority: "normal",
      authorUid: CHARLIE_UID,
      authorName: "Charlie",
      createdAt: new Date(Date.now() - 400),
    })
  );
});

test("Collaborative shared_playlists & public profile stats enforce membership, invite join, and owner delete", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const charlieDb = testEnv.authenticatedContext(CHARLIE_UID).firestore();
  const now = new Date(Date.now() - 1000);

  // Public stats fields allowed on user_directory for owner only
  await assertSucceeds(
    aliceDb.collection("user_directory").doc(ALICE_UID).set({
      ...directoryDoc(ALICE_UID, "alice.stats", "TUN-ALICE9"),
      friendsCount: 3,
      followingArtistsCount: 5,
      totalListeningSeconds: 4200,
      totalPlays: 31,
      topTrackTitle: "Tamally Maak",
      topTrackArtist: "Amr Diab",
      topArtistName: "Amr Diab",
    })
  );

  // Alice creates a collaborative playlist
  const spId = "sp_alice_1";
  await assertSucceeds(
    aliceDb.collection("shared_playlists").doc(spId).set({
      name: "Cairo Nights",
      description: "Road trip",
      ownerUid: ALICE_UID,
      ownerName: "Alice",
      inviteCode: "TUNIFY-CA99",
      coverUri: "",
      isPublic: true,
      memberUids: [ALICE_UID],
      collaborators: {
        [ALICE_UID]: { uid: ALICE_UID, name: "Alice", handle: "alice.stats", avatarUrl: "" },
      },
      tracks: [
        {
          trackId: "t1",
          title: "Tamally Maak",
          artist: "Amr Diab",
          durationMs: 240000,
          addedByUid: ALICE_UID,
          addedByName: "Alice",
          addedAtMs: Date.now() - 1000,
        },
      ],
      updatedAtMs: Date.now() - 1000,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Non-member Charlie cannot hijack track list directly
  await assertFails(
    charlieDb.collection("shared_playlists").doc(spId).update({
      tracks: [],
      updatedAtMs: Date.now(),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Bob joins via invite code (self-join update)
  await assertSucceeds(
    bobDb.collection("shared_playlists").doc(spId).update({
      memberUids: [ALICE_UID, BOB_UID],
      collaborators: {
        [ALICE_UID]: { uid: ALICE_UID, name: "Alice", handle: "alice.stats", avatarUrl: "" },
        [BOB_UID]: { uid: BOB_UID, name: "Bob", handle: "bob2", avatarUrl: "" },
      },
      updatedAtMs: Date.now(),
      updatedAt: new Date(Date.now() - 200),
    })
  );

  // Now collaborator Bob can co-edit tracks, and cannot delete Alice's playlist
  await assertSucceeds(
    bobDb.collection("shared_playlists").doc(spId).update({
      tracks: [
        {
          trackId: "t1",
          title: "Tamally Maak",
          artist: "Amr Diab",
          durationMs: 240000,
          addedByUid: ALICE_UID,
          addedByName: "Alice",
          addedAtMs: Date.now() - 1000,
        },
        {
          trackId: "t2",
          title: "El Bakht",
          artist: "Wegz",
          durationMs: 210000,
          addedByUid: BOB_UID,
          addedByName: "Bob",
          addedAtMs: Date.now(),
        },
      ],
      updatedAtMs: Date.now(),
      updatedAt: new Date(Date.now() - 100),
    })
  );
  await assertFails(bobDb.collection("shared_playlists").doc(spId).delete());

  // Bounded query succeeds, unbounded scan fails
  await assertSucceeds(
    bobDb.collection("shared_playlists").where("memberUids", "array-contains", BOB_UID).limit(30).get()
  );
  await assertFails(bobDb.collection("shared_playlists").get());

  // Owner Alice can delete
  await assertSucceeds(aliceDb.collection("shared_playlists").doc(spId).delete());
});
