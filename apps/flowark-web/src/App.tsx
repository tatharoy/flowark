import { NavLink, Navigate, Route, Routes } from 'react-router-dom';
import { useOrganizations, useProducts } from './api/hooks';
import { NewProductPage } from './pages/NewProductPage';
import { ConfirmProvider } from './components/ConfirmDialog';
import { InvestigatePage } from './pages/InvestigatePage';
import { OrganizationsPage } from './pages/OrganizationsPage';
import { PlatformsPage } from './pages/PlatformsPage';
import { SettingsPage } from './pages/SettingsPage';
import { SetupPage } from './pages/SetupPage';
import { SystemsPage } from './pages/SystemsPage';
import { WorkflowsPage } from './pages/WorkflowsPage';
import { ProductProvider, useProduct } from './product';
import { AttributesPage } from './pages/AttributesPage';
import { ExportPage } from './pages/ExportPage';
import { MOCK } from './design/mode';


const P = { fill: 'none', stroke: 'currentColor', strokeWidth: 1.5, strokeLinecap: 'round', strokeLinejoin: 'round' } as const;
const NAV_ICONS: Record<string, JSX.Element> = {
  investigate: <><circle cx="7" cy="7" r="4.5" {...P} /><path d="M10.5 10.5L14 14" {...P} /></>,
  dashboard: <><rect x="1" y="1" width="6" height="6" rx="1" {...P} /><rect x="9" y="1" width="6" height="6" rx="1" {...P} /><rect x="1" y="9" width="6" height="6" rx="1" {...P} /><rect x="9" y="9" width="6" height="6" rx="1" {...P} /></>,
  pulse: <><path d="M1 8a7 7 0 1114 0" {...P} /><path d="M8 8l2-3" {...P} /><circle cx="8" cy="8" r="1" fill="currentColor" /></>,
  setup: <><path d="M8 1v2M8 13v2M1 8h2M13 8h2M3.05 3.05l1.41 1.41M11.54 11.54l1.41 1.41M3.05 12.95l1.41-1.41M11.54 4.46l1.41-1.41" {...P} strokeWidth={1.3} /><circle cx="8" cy="8" r="2.5" {...P} /></>,
  platforms: <><path d="M8 2l6 3-6 3-6-3z" {...P} /><path d="M2 8l6 3 6-3" {...P} /><path d="M2 11l6 3 6-3" {...P} /></>,
  systems: <><rect x="2" y="2" width="12" height="5" rx="1.5" {...P} /><rect x="2" y="9" width="12" height="5" rx="1.5" {...P} /><circle cx="5" cy="4.5" r=".8" fill="currentColor" /><circle cx="5" cy="11.5" r=".8" fill="currentColor" /></>,
  workflows: <><circle cx="3" cy="8" r="2" {...P} /><circle cx="13" cy="4" r="2" {...P} /><circle cx="13" cy="12" r="2" {...P} /><path d="M5 7.5l6-3M5 8.5l6 3" {...P} strokeWidth={1.3} /></>,
  attributes: <><path d="M2 3h6l6 6-5 5-6-6V3z" {...P} /><circle cx="5.2" cy="6.2" r="1" fill="currentColor" /></>,
  settings: <><path d="M2 4h12M2 8h12M2 12h12" {...P} /><circle cx="5" cy="4" r="1.5" {...P} fill="var(--nav-bg)" /><circle cx="10" cy="8" r="1.5" {...P} fill="var(--nav-bg)" /><circle cx="7" cy="12" r="1.5" {...P} fill="var(--nav-bg)" /></>,
  export: <><ellipse cx="8" cy="4" rx="5" ry="2" {...P} /><path d="M3 4v4c0 1.1 2.2 2 5 2s5-.9 5-2V4M3 8v3.5c0 1.1 2.2 2 5 2 1 0 1.9-.1 2.7-.4" {...P} /><path d="M12 10v5M10 13l2 2 2-2" {...P} /></>,
  organizations: <><rect x="1" y="1" width="6" height="6" rx="1" {...P} /><circle cx="12" cy="4" r="3" {...P} /><path d="M4 13c0-2 1.5-3 4-3s4 1 4 3" {...P} /></>,
};

function NavIcon({ name }: { name: string }) {
  return <svg width="16" height="16" viewBox="0 0 16 16" aria-hidden="true" style={{ marginRight: 10, verticalAlign: '-3px' }}>{NAV_ICONS[name]}</svg>;
}

function Sidebar() {
  const { product, products, select } = useProduct();
  const orgs = useOrganizations().data ?? [];
  const link = ({ isActive }: { isActive: boolean }) => `nav-link${isActive ? ' active' : ''}`;
  return (
    <nav className="sidebar" aria-label="Main">
      <div className="brand">
        Flowark <small>MVP</small>
      </div>
      <div className="product-picker">
        <select aria-label="Product" value={product.id} onChange={(e) => select(Number(e.target.value))}>
          {orgs.length >= 2
            ? orgs.map((o) => (
                <optgroup key={o.id} label={o.name}>
                  {products.filter((p) => p.organizationId === o.id).map((p) => <option key={p.id} value={p.id}>{p.name}</option>)}
                </optgroup>
              ))
            : products.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.name}
                </option>
              ))}
        </select>
        <NavLink to="/products/new" className="small" style={{ display: 'block', marginTop: 6 }}>+ New product</NavLink>
      </div>
      <div className="nav-section">Investigate</div>
      <NavLink to="/investigate" className={link}><NavIcon name="investigate" />Investigate</NavLink>
      <div className="nav-section">Monitor</div>
      <span className="nav-link disabled"><NavIcon name="dashboard" />Dashboard</span>
      <span className="nav-link disabled"><NavIcon name="pulse" />Flow Pulse</span>
      <div className="nav-section">Configure</div>
      <NavLink to="/setup" className={link}><NavIcon name="setup" />Setup</NavLink>
      <NavLink to="/platforms" className={link}><NavIcon name="platforms" />Platforms</NavLink>
      <NavLink to="/systems" className={link}><NavIcon name="systems" />Systems</NavLink>
      <NavLink to="/workflows" className={link}><NavIcon name="workflows" />Workflows</NavLink>
      <NavLink to="/attributes" className={link}><NavIcon name="attributes" />Attributes &amp; Tools</NavLink>
      <NavLink to="/settings" className={link}><NavIcon name="settings" />Settings</NavLink>
      <div className="nav-section">Account</div>
      <NavLink to="/organizations" className={link}><NavIcon name="organizations" />Organizations</NavLink>
      <NavLink to="/export" className={link}><NavIcon name="export" />Data export</NavLink>
    </nav>
  );
}

/** Before any product exists (a fresh deployment), only Organizations is reachable: create an org, then a product. */
function BootstrapShell() {
  return (
    <div className="shell">
      <nav className="sidebar" aria-label="Main">
        <div className="brand">Flowark <small>MVP</small></div>
        <div className="nav-section">Account</div>
        <span className="nav-link active"><NavIcon name="organizations" />Organizations</span>
      </nav>
      <main className="main">
        <OrganizationsPage />
        <NewProductPage />
      </main>
    </div>
  );
}

export function App() {
  return <ConfirmProvider><AppBody /></ConfirmProvider>;
}

function AppBody() {
  const products = useProducts();
  if (products.data && products.data.length === 0) return <BootstrapShell />;
  return (
    <ProductProvider>
      <div className="shell">
        <Sidebar />
        <main className="main">
          {MOCK && <div className="mock-ribbon">Mock of the Flowark app · demo data in your browser · changes are not saved</div>}
          <Routes>
            <Route path="/" element={<Navigate to="/investigate" replace />} />
            <Route path="/investigate" element={<InvestigatePage />} />
            <Route path="/setup" element={<SetupPage />} />
            <Route path="/platforms" element={<PlatformsPage />} />
            <Route path="/systems" element={<SystemsPage />} />
            <Route path="/workflows" element={<WorkflowsPage />} />
            <Route path="/settings" element={<SettingsPage />} />
            <Route path="/attributes" element={<AttributesPage />} />
            <Route path="/organizations" element={<OrganizationsPage />} />
            <Route path="/export" element={<ExportPage />} />
            <Route path="/products/new" element={<NewProductPage />} />
            <Route path="*" element={<Navigate to="/investigate" replace />} />
          </Routes>
        </main>
      </div>
    </ProductProvider>
  );
}
