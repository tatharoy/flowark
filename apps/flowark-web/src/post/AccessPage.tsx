/** Post-MVP mock: Sign-in & roles (sign-in setup, groups to three roles, restricted systems) and the sign-in screens. Demo data only. */
import { useState } from 'react';
import { PageHead, Tabs } from '../components/common';
import { NotAllowed, canAdminInstallation, canAdminProduct, useDemo, type SignIn } from './demo';

type Tab = 'signin' | 'groups' | 'restricted' | 'screens';

const Y = <span className="y">✓</span>, N = <span className="n">–</span>;
const MATRIX: Array<[string, JSX.Element, JSX.Element, JSX.Element]> = [
  ['Investigate (links, and let Flowark check the systems)', Y, Y, Y], ['See Flow Pulse and its suggestions', Y, Y, Y],
  ['Systems, workflows, attributes of the product', N, Y, Y], ['Product settings: Product, Teams, Flow Pulse, restricted systems', N, Y, Y], ['Audit log of the product', N, Y, Y],
  ['Organizations, environments, tools, platforms', N, N, Y], ['Connectors, AI model, PII masking, Deployment', N, N, Y], ['Sign-in and groups', N, N, Y], ['Whole audit log', N, N, Y],
];

function SignInSetup() {
  const { signIn, setSignIn, toast } = useDemo();
  const [basic, setBasic] = useState<'ldap' | 'proxy' | 'local'>('ldap');
  const card = (value: SignIn, title: string, text: string) => (
    <label className={`radio-card${signIn === value ? ' selected' : ''}`}><input type="radio" name="method" checked={signIn === value} onChange={() => setSignIn(value)} /><span><b>{title}</b><small>{text}</small></span></label>
  );
  const bcard = (value: typeof basic, title: string, text: string) => (
    <label className={`radio-card${basic === value ? ' selected' : ''}`}><input type="radio" name="basic" checked={basic === value} onChange={() => setBasic(value)} /><span><b>{title}</b><small>{text}</small></span></label>
  );
  return (
    <>
      <div className="card stack"><h2>How people sign in</h2>
        <div className="method">
          {card('sso', 'Company sign-in (SSO)', 'Your identity provider: Okta, Entra ID, Google, Ping, Keycloak. Groups come from it. Recommended.')}
          {card('basic', 'Username and password', "Against a directory you already have, or Flowark's own small user list.")}
          {card('none', 'Not set up', 'No sign-in. Everyone can do everything. For a trial only.')}
        </div>
      </div>
      {signIn === 'sso' && (
        <div className="card stack"><h2>Identity provider</h2>
          <div className="grid">
            <label className="field">Protocol<select><option>OpenID Connect</option><option>SAML 2.0</option></select></label>
            <label className="field">Issuer<input className="secret" defaultValue="https://acme.okta.com" /></label>
            <label className="field">Client id<input className="secret" defaultValue="0oa9flowark" /></label>
            <label className="field">Client secret (secret reference)<input className="secret" defaultValue="secret/flowark/oidc#client_secret" /></label>
            <label className="field">Groups come from<input className="secret" defaultValue="claim: groups" /></label>
          </div>
          <div className="row"><a href="#/login?m=sso"><button className="small">Preview the sign-in screen</button></a><button className="small" onClick={() => toast('Test sign-in opened in a new window. Your groups: sre, flowark-admins. Nothing saved.')}>Test sign-in</button></div>
        </div>
      )}
      {signIn === 'basic' && (
        <div className="card stack"><h2>Where usernames and passwords are checked</h2>
          <div className="method">
            {bcard('ldap', 'Your directory (LDAP / Active Directory)', "Flowark asks the directory to check the password and reads the person's groups. Flowark keeps no passwords. Recommended if you have no SSO.")}
            {bcard('proxy', 'Your existing sign-in service', 'A sign-in proxy in front of Flowark (oauth2-proxy, Authelia, your gateway) checks the user and passes the name and groups in headers. Flowark trusts only that proxy.')}
            {bcard('local', "Flowark's own user list", 'Built in, for small teams or air-gapped installs. Flowark stores password hashes (Argon2), never the passwords.')}
          </div>
          {basic === 'ldap' && <div className="grid">
            <label className="field">Directory URL<input className="secret" defaultValue="ldaps://ad.acme.internal:636" /></label>
            <label className="field">Search base<input className="secret" defaultValue="OU=People,DC=acme,DC=internal" /></label>
            <label className="field">Bind account (secret reference)<input className="secret" defaultValue="secret/flowark/ldap#bind" /></label>
            <label className="field">Groups from<input className="secret" defaultValue="memberOf" /></label></div>}
          {basic === 'proxy' && <>
            <div className="grid">
              <label className="field">User header<input className="secret" defaultValue="X-Forwarded-User" /></label>
              <label className="field">Groups header<input className="secret" defaultValue="X-Forwarded-Groups" /></label>
              <label className="field">Trust only requests from<input className="secret" defaultValue="10.20.0.0/24 (the sign-in proxy)" /></label>
              <label className="field">Sign-out URL<input className="secret" defaultValue="https://auth.acme.internal/oauth2/sign_out" /></label></div>
            <p className="small muted" style={{ margin: 0 }}>Flowark shows no sign-in screen of its own in this mode: the proxy does.</p></>}
          {basic === 'local' && <>
            <table><thead><tr><th>Username</th><th>Group</th><th /></tr></thead><tbody>
              <tr><td className="mono">priya</td><td className="mono">flowark-admins</td><td><button className="small" onClick={() => toast('Sends a one-time link to set a new password.')}>Reset password</button></td></tr>
              <tr><td className="mono">sam</td><td className="mono">payments-oncall</td><td><button className="small" onClick={() => toast('Sends a one-time link to set a new password.')}>Reset password</button></td></tr>
            </tbody></table>
            <button className="small" onClick={() => toast('Asks for a username, e-mail and group; the person sets a password through a one-time link.')}>+ Add user</button>
            <p className="small muted" style={{ margin: 0 }}>Passwords of at least 12 characters, locked for 15 minutes after 5 failed tries. The groups here work like a directory's groups in "Groups and roles".</p></>}
          <div className="row"><a href="#/login?m=basic"><button className="small">Preview the sign-in screen</button></a></div>
        </div>
      )}
      {signIn === 'none' && <div className="danger-banner"><b>Not for production.</b> Without sign-in anyone who can open Flowark is a Flowark Admin: they can change tools, connectors, the AI model and every product, and let Flowark read your tools. Every page shows a red bar until sign-in is set up.</div>}
      <div className="actions"><button onClick={() => toast('Saved. Recorded in the audit log.')}>Save</button></div>
    </>
  );
}

function Groups() {
  const { toast } = useDemo();
  const rows: Array<[string, string, string, string]> = [
    ['flowark-admins', 'fa', 'Flowark Admin', 'whole installation'], ['payments-leads', 'pa', 'Product Admin', 'Flowark Demo'], ['logistics-leads', 'pa', 'Product Admin', 'Logistics Platform'],
    ['sre', 'pi', 'Product Investigator', 'all products'], ['payments-oncall', 'pi', 'Product Investigator', 'Flowark Demo'],
  ];
  return (
    <>
      <p className="lead">People are not managed here, only groups. Whoever is in a group gets its role at sign-in; someone in several groups gets all of their roles.</p>
      <div className="card stack"><h2>Groups to roles</h2>
        <table><thead><tr><th>Group</th><th>Role</th><th>Products</th><th /></tr></thead><tbody>
          {rows.map(([g, c, r, p]) => <tr key={g}><td className="mono">{g}</td><td><span className={`role ${c}`}>{r}</span></td><td className={c === 'fa' ? 'muted small' : undefined}>{p}</td><td><button className="icon-btn" title="Remove" onClick={() => toast('Row removed.')}>✕</button></td></tr>)}
        </tbody></table>
        <button className="small" onClick={() => toast('Adds a row: group name, role, and products for the two product roles.')}>+ Add group</button>
      </div>
      <div className="card"><h2>What each role can do</h2><div className="table-scroll"><table className="matrix">
        <thead><tr><th>Can</th><th><span className="role pi">Product Investigator</span></th><th><span className="role pa">Product Admin</span></th><th><span className="role fa">Flowark Admin</span></th></tr></thead>
        <tbody>{MATRIX.map(([c, a, b, d]) => <tr key={c}><td>{c}</td><td>{a}</td><td>{b}</td><td>{d}</td></tr>)}</tbody></table></div></div>
      <p className="muted small">Anyone who signs in but is in none of these groups sees a "no access" page.</p>
    </>
  );
}

function Restricted() {
  const { toast } = useDemo();
  return (
    <>
      <p className="lead">Set by the Product Admin. For people outside the listed groups Flowark shows the system's status (OK, failed) but not its evidence, values or log lines, in Investigate, Flow Pulse and e-mails.</p>
      <div className="row" style={{ marginBottom: 8 }}><span style={{ flex: 1 }} /><button className="primary" onClick={() => toast('Pick a system and the groups that may see its details.')}>+ Restrict a system</button></div>
      <div className="card" style={{ padding: 0 }}><table className="dr-res"><thead><tr><th>System</th><th>Details visible to</th><th>Others see</th><th /></tr></thead><tbody>
        <tr><td><b>Payments DB</b><div className="dr-sysmeta">database · AWS data services</div></td><td className="mono">payments-oncall, payments-leads</td><td className="small">status and links only</td><td><button className="small" onClick={() => toast('Edit who may see Payments DB details.')}>Edit</button></td></tr>
        <tr><td><b>Stripe API</b><div className="dr-sysmeta">external SaaS</div></td><td className="mono">payments-leads</td><td className="small">status and links only</td><td><button className="small" onClick={() => toast('Edit.')}>Edit</button></td></tr>
      </tbody></table></div>
      <p className="muted small">The links still open the tool, where the tool's own permissions apply.</p>
    </>
  );
}

function Screens() {
  const { toast } = useDemo();
  return (
    <>
      <p className="lead">The sign-in screens people see. They are shown without the menu in a real installation.</p>
      <div className="grid-2">
        <div className="login stack"><div><div className="logo">Flowark</div><div className="muted small">Acme · production installation</div></div>
          <button className="primary wide" onClick={() => toast('Redirects to Okta.')}>Sign in with Okta</button>
          <p className="small muted" style={{ margin: 0 }}>You will come back here after signing in. Trouble signing in? Contact the Flowark admins (flowark-admins@acme.example).</p></div>
        <div className="login stack"><div><div className="logo">Flowark</div><div className="muted small">Sign in with your Acme directory account</div></div>
          <label className="field">Username<input defaultValue="sam.okoro" /></label><label className="field">Password<input type="password" defaultValue="xxxxxxxxxxxx" /></label>
          <button className="primary wide" onClick={() => toast('Signed in as Product Investigator (Flowark Demo).')}>Sign in</button>
          <div className="alert err" style={{ margin: 0 }}>Wrong username or password. 3 tries left before a 15-minute lock.</div>
          <p className="small muted" style={{ margin: 0 }}>Forgot your password? Reset it in the directory (it is your Windows password).</p></div>
        <div className="login stack"><div className="logo">Flowark</div><h2 style={{ margin: 0, fontSize: 16 }}>You are signed in, but have no access</h2>
          <p className="small muted" style={{ margin: 0 }}>Sam Okoro (sam.okoro@acme.example) is in none of the groups Flowark knows. Ask the Flowark admins to add one of your groups, or to add you to <span className="mono">payments-oncall</span>.</p>
          <button className="wide" onClick={() => toast('Signed out.')}>Sign out</button></div>
        <div className="login stack"><div className="logo">Flowark</div><div className="alert err" style={{ margin: 0 }}><b>Okta did not answer.</b> Try again in a few minutes. People already signed in keep working.</div>
          <button className="primary wide" onClick={() => toast('Retrying.')}>Try again</button></div>
      </div>
    </>
  );
}

export function AccessPage() {
  const { role } = useDemo();
  const [tab, setTab] = useState<Tab>('signin');
  if (!canAdminProduct(role)) return <div><PageHead title="Sign-in & roles" /><NotAllowed title="Only admins see this">Flowark Admins manage sign-in and groups; Product Admins manage restricted systems of their product.</NotAllowed></div>;
  const tabs: Array<{ id: Tab; label: string }> = [{ id: 'signin', label: 'Sign-in' }, { id: 'groups', label: 'Groups and roles' }, { id: 'restricted', label: 'Restricted systems' }, { id: 'screens', label: 'Sign-in screens' }];
  const visible = canAdminInstallation(role) ? tabs : tabs.filter((t) => t.id === 'restricted');
  const active = visible.some((t) => t.id === tab) ? tab : visible[0].id;
  return (
    <div>
      <PageHead title="Sign-in & roles" />
      <Tabs<Tab> tabs={visible} active={active} onChange={setTab} />
      {active === 'signin' && <SignInSetup />}{active === 'groups' && <Groups />}{active === 'restricted' && <Restricted />}{active === 'screens' && <Screens />}
    </div>
  );
}

/** The sign-in screen on its own, without the menu (opened from "Preview the sign-in screen"). */
export function LoginPreview() {
  const { toast } = useDemo();
  const basic = window.location.hash.includes('m=basic');
  return (
    <div className="login-wrap"><div className="login stack">
      <div><div className="logo">Flowark</div><div className="muted small">{basic ? 'Sign in with your Acme directory account' : 'Acme · production installation'}</div></div>
      {basic ? (
        <>
          <label className="field">Username<input defaultValue="sam.okoro" /></label><label className="field">Password<input type="password" defaultValue="xxxxxxxxxxxx" /></label>
          <button className="primary wide" onClick={() => toast('Signed in as Product Investigator (Flowark Demo).')}>Sign in</button>
        </>
      ) : <button className="primary wide" onClick={() => toast('Redirects to Okta.')}>Sign in with Okta</button>}
      <p className="small muted" style={{ margin: 0 }}><a href="#/access">← Back to the settings</a></p>
    </div></div>
  );
}
