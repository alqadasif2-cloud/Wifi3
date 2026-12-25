import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import express, { Request, Response } from 'express';
import { getApp, getApps, initializeApp } from 'firebase-admin/app';
import { DecodedIdToken, getAuth } from 'firebase-admin/auth';
import { getFirestore } from 'firebase-admin/firestore';
import { createServer as createViteServer } from 'vite';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const OWNER_UID = 'uRVaOWcCLOcm8eWQNolPjryhvco2';
const BOOTSTRAP_ADMIN_EMAIL = 'lat53312@gmail.com';
const VALID_ID_RE = /^[a-zA-Z0-9_-]{1,128}$/;

interface FirebaseAppletConfig {
  projectId: string;
  firestoreDatabaseId?: string;
}

const configPath = path.resolve(__dirname, 'firebase-applet-config.json');
const firebaseConfig = JSON.parse(fs.readFileSync(configPath, 'utf-8')) as FirebaseAppletConfig;

const adminApp = getApps().length
  ? getApp()
  : initializeApp({ projectId: firebaseConfig.projectId });

const adminAuth = getAuth(adminApp);
const adminDb =
  firebaseConfig.firestoreDatabaseId && firebaseConfig.firestoreDatabaseId !== '(default)'
    ? getFirestore(adminApp, firebaseConfig.firestoreDatabaseId)
    : getFirestore(adminApp);

function extractBearerToken(req: Request): string | null {
  const header = req.headers.authorization;
  if (!header || !header.startsWith('Bearer ')) return null;
  const token = header.slice('Bearer '.length).trim();
  return token || null;
}

async function verifyOwnerRequest(req: Request, res: Response): Promise<DecodedIdToken | null> {
  const token = extractBearerToken(req);
  if (!token) {
    res.status(401).json({ error: 'Missing Authorization Bearer token', code: 'UNAUTHENTICATED' });
    return null;
  }

  let decoded: DecodedIdToken;
  try {
    decoded = await adminAuth.verifyIdToken(token);
  } catch {
    res.status(401).json({ error: 'Invalid or expired Firebase ID token', code: 'INVALID_TOKEN' });
    return null;
  }

  if (decoded.uid === OWNER_UID) return decoded;
  if (decoded.email?.toLowerCase() === BOOTSTRAP_ADMIN_EMAIL && decoded.email_verified === true) {
    return decoded;
  }

  try {
    const marker = await adminDb.collection('admins').doc(decoded.uid).get();
    if (marker.exists) return decoded;
  } catch {
    // Fall through to 403 below if Firestore marker lookup fails
  }

  res.status(403).json({ error: 'Forbidden: owner access required', code: 'FORBIDDEN' });
  return null;
}

function classifyAdminError(err: unknown): { status: number; code: string; message: string } {
  const message = err instanceof Error ? err.message : String(err);
  if (
    /permission|insufficient|forbidden|PERMISSION_DENIED|iam\.serviceAccounts\.signBlob|credential|UNAUTHENTICATED/i.test(
      message
    )
  ) {
    return { status: 403, code: 'IAM_MISSING', message };
  }
  return { status: 500, code: 'INTERNAL_ERROR', message };
}

function deriveUsername(email?: string, displayName?: string, uid = ''): string {
  const cleanDisplay = (displayName || '').trim();
  if (cleanDisplay) return cleanDisplay;
  if (email) {
    return email.split('@')[0] || uid;
  }
  return uid || 'user';
}

async function startServer() {
  const app = express();
  app.use(express.json());

  app.get('/api/admin/users', async (req: Request, res: Response) => {
    const decoded = await verifyOwnerRequest(req, res);
    if (!decoded) return;

    try {
      const merged = new Map<
        string,
        { uid: string; username: string; phoneNumber: string; createdAtMs: number; source: 'auth' | 'profile' }
      >();

      const authList = await adminAuth.listUsers(1000);
      for (const u of authList.users) {
        const createdMs = u.metadata.creationTime ? Date.parse(u.metadata.creationTime) : 0;
        merged.set(u.uid, {
          uid: u.uid,
          username: deriveUsername(u.email, u.displayName, u.uid),
          phoneNumber: (u.phoneNumber || '').trim(),
          createdAtMs: Number.isFinite(createdMs) ? createdMs : 0,
          source: 'auth',
        });
      }

      try {
        const profileSnap = await adminDb.collection('profiles').limit(1000).get();
        for (const d of profileSnap.docs) {
          const data = d.data();
          const uid = typeof data.uid === 'string' && data.uid ? data.uid : d.id;
          const profileName = typeof data.username === 'string' ? data.username.trim() : '';
          const profilePhone = typeof data.phoneNumber === 'string' ? data.phoneNumber.trim() : '';
          const profileTs = data.createdAt?.toMillis?.() ?? 0;
          const existing = merged.get(uid);
          if (existing) {
            merged.set(uid, {
              ...existing,
              username: profileName || existing.username,
              phoneNumber: profilePhone || existing.phoneNumber,
              createdAtMs: existing.createdAtMs || (typeof profileTs === 'number' ? profileTs : 0),
            });
          } else {
            merged.set(uid, {
              uid,
              username: profileName || uid,
              phoneNumber: profilePhone,
              createdAtMs: typeof profileTs === 'number' ? profileTs : 0,
              source: 'profile',
            });
          }
        }
      } catch {
        // Return Auth users even if Firestore viewer role isn't granted yet
      }

      const users = Array.from(merged.values()).sort((a, b) => b.createdAtMs - a.createdAtMs);
      res.json({ users });
    } catch (err) {
      const info = classifyAdminError(err);
      res.status(info.status).json({ error: info.message, code: info.code });
    }
  });

  app.post('/api/admin/impersonate', async (req: Request, res: Response) => {
    const decoded = await verifyOwnerRequest(req, res);
    if (!decoded) return;

    const rawUid = typeof req.body?.uid === 'string' ? req.body.uid.trim() : '';
    if (!VALID_ID_RE.test(rawUid)) {
      res.status(400).json({ error: 'Invalid target uid', code: 'INVALID_UID' });
      return;
    }

    try {
      const targetUser = await adminAuth.getUser(rawUid);
      const customToken = await adminAuth.createCustomToken(targetUser.uid, {
        impersonatedBy: decoded.uid,
      });
      res.json({
        customToken,
        uid: targetUser.uid,
        username: deriveUsername(targetUser.email, targetUser.displayName, targetUser.uid),
      });
    } catch (err) {
      const info = classifyAdminError(err);
      res.status(info.status).json({ error: info.message, code: info.code });
    }
  });

  const isProd = process.env.NODE_ENV === 'production';
  if (!isProd) {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distDir = path.resolve(__dirname, 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  const port = Number(process.env.PORT || 3000);
  app.listen(port, '0.0.0.0', () => {
    console.log(`Server running on http://0.0.0.0:${port}`);
  });
}

void startServer();
