import { fireEvent, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { openApp, sent, useBackend } from './harness';
import { rowAction } from '../test/helpers';

const puts = (re: RegExp) => sent.filter((s) => s.method === 'PUT' && re.test(s.path));

async function openItemJson(path: string, rowName: string, rowSelector: string) {
  await openApp(path);
  const row = (await screen.findByText(rowName)).closest(rowSelector) as HTMLElement;
  await rowAction(row, 'Edit as JSON');
  const card = await screen.findByRole('generic', { name: /^Edit \w+ JSON$/ });
  const box = within(card).getByRole('textbox') as HTMLTextAreaElement;
  await waitFor(() => expect(box.value).toContain('"name"'));
  return { card, box, json: () => JSON.parse(box.value) as Record<string, unknown> & { systems: string[]; connections: Array<Record<string, unknown>> } };
}

const validate = (card: HTMLElement) => userEvent.click(within(card).getByRole('button', { name: 'Validate' }));

/** Upload JSON and Edit as JSON on the configuration pages, against the in-browser API (recorded demo data). */
describe('JSON definitions (integration)', () => {
  useBackend();

  it('shouldShowAWorkflowAsDeterministicJsonWithNamesNotIds', async () => {
    const { json } = await openItemJson('/workflows', 'Create Payment', '.wf-card');
    const def = json();
    expect(Object.keys(def).slice(0, 3)).toEqual(['name', 'description', 'entryPoint']);
    expect(def.systems).toContain('API Gateway');
    expect(def.connections[0]).toHaveProperty('from');
    expect(def.connections[0]).not.toHaveProperty('fromSystemId');
  });

  it('shouldValidateAnEditedWorkflowListTheChangesThenSaveInPlace', async () => {
    const { card, box, json } = await openItemJson('/workflows', 'Create Payment', '.wf-card');
    const def = json();
    def.systems.push('Redis Cache');
    def.connections.push({ from: def.systems[1], to: 'Redis Cache', protocol: 'http', mode: 'sync' });
    fireEvent.change(box, { target: { value: JSON.stringify(def) } });
    expect(within(card).getByRole('button', { name: 'Save' })).toBeDisabled();
    await validate(card);
    expect(await within(card).findByText(/system added: Redis Cache/)).toBeInTheDocument();
    await userEvent.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(puts(/\/workflows\/\d+\/definition$/)).toHaveLength(1));
    expect(await within(card).findByRole('status')).toHaveTextContent('Saved');
  });

  it('shouldTurnAWorkflowIntoAScheduledJobAndRefuseAMethodOnIt', async () => {
    const { card, box, json } = await openItemJson('/workflows', 'Create Payment', '.wf-card');
    const def = json() as Record<string, unknown> & { entryPoint: Record<string, unknown>; systems: string[]; connections: Array<Record<string, unknown>> };
    expect(def.entryPoint.type).toBe('http');
    def.entryPoint = { system: def.entryPoint.system, type: 'schedule', method: 'POST', endpoint: '0 2 * * *' };
    def.connections[0].protocol = 'cache_read';
    fireEvent.change(box, { target: { value: JSON.stringify(def) } });
    await validate(card);
    expect(await within(card).findByRole('alert')).toHaveTextContent('only http entry points have a');
    delete def.entryPoint.method;
    fireEvent.change(box, { target: { value: JSON.stringify(def) } });
    await validate(card);
    await waitFor(() => expect(within(card).getByRole('button', { name: 'Save' })).toBeEnabled());
    await userEvent.click(within(card).getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(puts(/\/workflows\/\d+\/definition$/)).toHaveLength(1));
  });

  it('shouldRejectAnUnknownProtocolOrBadJsonWithAClearMessageAndNotSave', async () => {
    const { card, box, json } = await openItemJson('/workflows', 'Create Payment', '.wf-card');
    const def = json();
    def.connections[0].protocol = 'carrier_pigeon';
    fireEvent.change(box, { target: { value: JSON.stringify(def) } });
    await validate(card);
    expect(await within(card).findByRole('alert')).toHaveTextContent("'protocol' must be one of");
    expect(within(card).getByRole('button', { name: 'Save' })).toBeDisabled();
    fireEvent.change(box, { target: { value: '{ not json' } });
    await validate(card);
    expect(await within(card).findByRole('alert')).toHaveTextContent('not valid JSON');
    expect(puts(/definition/)).toHaveLength(0);
  });

  it('shouldUpsertSystemsFromAListUpdatingOneAndCreatingAnother', async () => {
    await openApp('/systems');
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('System definition');
    fireEvent.change(within(card).getByLabelText('System definition JSON'), { target: { value: JSON.stringify([
      { name: 'Payment API', type: 'application', platform: 'AWS EKS cluster', metadata: { owner: 'Payments' } },
      { name: 'refund-svc', type: 'application', platform: 'AWS EKS cluster' },
    ]) } });
    await validate(card);
    const result = await screen.findByLabelText('Validation result');
    expect(within(result).getByText('refund-svc').closest('tr')).toHaveTextContent('create');
    expect(within(result).getByText('Payment API').closest('tr')).toHaveTextContent('update');
    await userEvent.click(within(card).getByRole('button', { name: 'Apply' }));
    expect(await screen.findByText('Applied.')).toBeInTheDocument();
    expect(puts(/\/systems\/definitions$/)).toHaveLength(1);
    await userEvent.click(within(card).getByRole('button', { name: 'Close' }));
    expect(await screen.findByText('refund-svc')).toBeInTheDocument();
  });

  it('shouldLoadTheCurrentSystemsAndValidateThemUnchanged', async () => {
    await openApp('/systems');
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('System definition');
    await userEvent.click(within(card).getByRole('button', { name: 'Load current definition' }));
    const box = within(card).getByLabelText('System definition JSON') as HTMLTextAreaElement;
    await waitFor(() => expect(box.value).toContain('"platform"'));
    await validate(card);
    const result = await screen.findByLabelText('Validation result');
    expect(within(result).queryByText('update')).not.toBeInTheDocument();
    expect(within(result).getAllByText('unchanged').length).toBeGreaterThan(5);
  });

  it('shouldRefuseSyncDeletingASystemThatAWorkflowUses', async () => {
    await openApp('/systems');
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('System definition');
    fireEvent.change(within(card).getByLabelText('System definition JSON'), { target: { value: '[{"name":"Payment API","type":"application","platform":"AWS EKS cluster"}]' } });
    await userEvent.selectOptions(within(card).getByLabelText('Mode'), 'sync');
    await validate(card);
    expect(await screen.findByRole('alert')).toHaveTextContent('is used by workflow(s)');
  });

  it('shouldNameTheUnknownPlatformAndFieldInASystemUpload', async () => {
    await openApp('/systems');
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('System definition');
    fireEvent.change(within(card).getByLabelText('System definition JSON'), { target: { value: '{"name":"x","type":"application","platform":"Nowhere","colour":"red"}' } });
    await validate(card);
    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent("unknown platform 'Nowhere'");
    expect(alert).toHaveTextContent("unknown field 'colour'");
  });

  it('shouldExplainTheSystemFormatFromTheProductSchema', async () => {
    await openApp('/systems');
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('System definition');
    await userEvent.click(within(card).getByRole('button', { name: 'How is the JSON formatted?' }));
    const drawer = await screen.findByLabelText('System definition format');
    expect(await within(drawer).findByText('One system, or a list of them')).toBeInTheDocument();
    expect(within(drawer).getAllByText('platform').length).toBeGreaterThan(0);
    await userEvent.click(within(drawer).getByRole('tab', { name: 'Raw schema' }));
    expect(within(drawer).getByLabelText('Raw JSON Schema')).toHaveTextContent('Flowark system definition');
  });

  it('shouldOfferJsonOnlyForPrivatePlatformsAndRefuseAnOrganizationPlatformName', async () => {
    await openApp('/platforms');
    const shared = (await screen.findByText('AWS EKS cluster')).closest('tr') as HTMLElement;
    expect(within(shared).queryByRole('button', { name: 'Edit as JSON' })).not.toBeInTheDocument();
    const own = screen.getByText('Stripe').closest('tr') as HTMLElement;
    expect(within(own).getByRole('button', { name: 'Edit as JSON' })).toBeInTheDocument();
    await userEvent.click(screen.getByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('Private platform definition');
    fireEvent.change(within(card).getByLabelText('Private platform definition JSON'), { target: { value: '{"name":"AWS EKS cluster","deploymentModel":"cloud"}' } });
    await validate(card);
    expect(await screen.findByRole('alert')).toHaveTextContent('is an organization platform');
  });

  it('shouldAddAndEditOrganizationPlatformsAsJson', async () => {
    await openApp('/organizations');
    await userEvent.click(await screen.findByRole('button', { name: 'Default organization' }));
    await userEvent.click(screen.getByRole('tab', { name: 'Platforms' }));
    await userEvent.click(await screen.findByRole('button', { name: 'Upload JSON' }));
    const card = await screen.findByLabelText('Platform definition');
    fireEvent.change(within(card).getByLabelText('Platform definition JSON'), { target: { value: '[{"name":"Azure AKS","deploymentModel":"cloud","provider":"azure","type":"aks","locations":[{"name":"eastus","default":true}]}]' } });
    await validate(card);
    expect(await screen.findByText('create')).toBeInTheDocument();
    await userEvent.click(within(card).getByRole('button', { name: 'Apply' }));
    expect(await screen.findByText('Applied.')).toBeInTheDocument();
    await userEvent.click(within(card).getByRole('button', { name: 'Close' }));
    const row = (await screen.findByText('Azure AKS')).closest('tr') as HTMLElement;
    await userEvent.click(within(row).getByRole('button', { name: 'Edit as JSON' }));
    const editor = await screen.findByLabelText('Edit platform JSON');
    await waitFor(() => expect((within(editor).getByRole('textbox') as HTMLTextAreaElement).value).toContain('"provider": "azure"'));
  });
});
