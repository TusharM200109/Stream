const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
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

test("Unauthenticated user cannot read or write playlists or favorites", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("playlists").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("favorites").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      themeMode: "DARK",
      offlineOnly: false,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner can create/update user profile, playlists, playlist tracks, and favorites", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Alice",
      themeMode: "DARK",
      offlineOnly: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      themeMode: "LIGHT",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Create playlist (no @DocumentId id key)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").doc("pl_1").set({
      userId: ALICE_UID,
      name: "Late Night Drive",
      description: "Synthwave & chill",
      trackCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // List own playlists (empty or populated)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").get()
  );

  // Add track to existing playlist
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").doc("pl_1").collection("tracks").doc("trk_1").set({
      userId: ALICE_UID,
      playlistId: "pl_1",
      trackId: "trk_1",
      title: "Midnight Pulse",
      artist: "Pulse Artist",
      thumbnailUrl: "https://example.com/thumb.jpg",
      streamUrl: "https://example.com/audio.mp3",
      videoUrl: "https://example.com/video.mp4",
      durationMs: 210000,
      hasVideo: true,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Add favorite
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("favorites").doc("trk_1").set({
      userId: ALICE_UID,
      trackId: "trk_1",
      title: "Midnight Pulse",
      artist: "Pulse Artist",
      thumbnailUrl: "https://example.com/thumb.jpg",
      streamUrl: "https://example.com/audio.mp3",
      durationMs: 210000,
      hasVideo: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});

test("Rejects cross-user access, ghost fields, future timestamps, and orphan tracks", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const ts = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").doc("pl_1").set({
      userId: ALICE_UID,
      name: "Alice Mix",
      trackCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Bob cannot read or write Alice's playlists
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("playlists").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("playlists").doc("pl_1").update({
      name: "Hijacked",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Ghost field (@DocumentId 'id') rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").doc("pl_2").set({
      id: "pl_2",
      userId: ALICE_UID,
      name: "Ghost Field",
      trackCount: 0,
      createdAt: ts,
      updatedAt: ts,
    })
  );

  // Tampered future timestamp rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").doc("pl_3").set({
      userId: ALICE_UID,
      name: "Future Mix",
      trackCount: 0,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Orphan playlist track without parent playlist rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("playlists").doc("missing_pl").collection("tracks").doc("trk_1").set({
      userId: ALICE_UID,
      playlistId: "missing_pl",
      trackId: "trk_1",
      title: "Orphan",
      artist: "None",
      thumbnailUrl: "",
      streamUrl: "https://example.com/a.mp3",
      durationMs: 120000,
      hasVideo: false,
      createdAt: ts,
      updatedAt: ts,
    })
  );
});
