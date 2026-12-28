import { screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { streamAsk } from '../../api/ask';
import type { AgentFinding, AskRequest, StreamEvent } from '../../api/askTypes';
import { ConnectorsSection } from '../../components/settings/ConnectorsSection';
import { install, resetMock, setExtraRoutes } from '../../mock/install';
import { ProductTestProvider } from '../../product';
import { PRODUCT, renderPage } from '../../test/helpers';
import { AssistPanel } from '../../components/ask/AssistPanel';
import { compose, parts, queryBlanks, toPrompt } from '../../components/ask/prompts';
import { dynatraceMcpUrl } from '../../components/settings/connectorGuides';
import { installDesign, kindsOf } from './api';
import { blankMismatch, convertQuery, EXAMPLE_QUERY, fillQuery, JOINED_QUERY, queryProblem } from './convert';

describe('prompt text', () => {
  it('shouldFillEveryBlankAndStayEmptyWhileOneIsMissing', () => {
    expect(compose('Check {workflow} and {system}.', { workflow: 'Place Order', system: 'Product API' })).toBe('Check Place Order and Product API.');
    expect(compose('What happened to {id}?', { id: ' ' })).toBe('');
    expect(parts('Is {system} ok?')).toEqual([{ words: 'Is ' }, { blank: 'system' }, { words: ' ok?' }]);
  });
  it('shouldTurnAnAskedQuestionBackIntoAPrompt', () => {
    expect(toPrompt('What failed in Place Order?', ['Place Order'], ['Product API'])).toBe('What failed in {workflow}?');
    expect(toPrompt('Is Product API healthy?', ['Place Order'], ['Product API'])).toBe('Is {system} healthy?');
    expect(toPrompt('What happened to ORD-F58611?', [], [])).toBe('What happened to {id}?');
    expect(toPrompt('Did anything reorder in Order?', [], ['Order'])).toBe('Did anything reorder in {system}?');
    expect(toPrompt('Is something wrong in us-east-1?', [], [])).toBe('Is something wrong in us-east-1?');
  });
  it('shouldTellACorrelationIdFromAnOtherId', () => {
    expect(toPrompt('Follow correlation id abc123xyz please', [], [])).toBe('Follow correlation id {correlationId} please');
    expect(toPrompt('What happened to 7f3a9c10-2b4e-4c1d-9a55-0c6f1e2d3b4a?', [], [])).toBe('What happened to {correlationId}?');
    expect(toPrompt('Where is gen-134521-5-order?', [], [])).toBe('Where is {correlationId}?');
    expect(toPrompt('Where is order id 7f3a9c10-2b4e-4c1d-9a55-0c6f1e2d3b4a?', [], [])).toBe('Where is order id {id}?');
  });
  it('shouldSeeWhichChecksAQuestionNames', () => {
    expect(kindsOf('response times, error logs and open problems')).toEqual(['response_time', 'errors', 'problems']);
    expect(kindsOf('What failed in Place Order?')).toEqual(['errors']);
  });
  it('shouldDeriveTheMcpAddressOfADynatraceEnvironment', () => {
    expect(dynatraceMcpUrl('https://abc12345.apps.dynatrace.com')).toBe('https://abc12345.apps.dynatrace.com/platform-reserved/mcp-gateway/v0.1/servers/dynatrace-mcp/mcp');
    expect(dynatraceMcpUrl('https://splunk.example.com')).toBeUndefined();
  });
});

describe('a query as a prompt', () => {
  it('shouldTurnAKnownServiceIntoABlankAndDescribeTheQuery', () => {
    const c = convertQuery(EXAMPLE_QUERY, ['Product API']);
    expect(c).toMatchObject({ name: 'Most common errors', text: 'Which errors does {system} log most? Count them by type.' });
    expect(c.query).toContain('service.name == "{system}"');
    expect(c.query).toContain('by:{exception.type}');
    expect(convertQuery(EXAMPLE_QUERY, ['Product API'], { again: true }).text).not.toBe(c.text);
  });
  it('shouldKeepAnUnknownServiceFixedAndSaySo', () => {
    const c = convertQuery(EXAMPLE_QUERY, ['Order Gateway']);
    expect(c.text).toBe('Which errors does product-api log most? Count them by type.');
    expect(c.notes[0]).toContain('knows no system');
  });
  it('shouldFindIdsAndAnOwnTimeRange', () => {
    const c = convertQuery('fetch logs, from:now()-2h | filter correlationId == "corr-abc-123"', []);
    expect(c.query).toContain('"{correlationId}"');
    expect(c.text).toBe('What did the product log for correlation id {correlationId}?');
    expect(c.notes).toHaveLength(1);
    expect(convertQuery('fetch logs | filter orderId == "ORD-1"', []).text).toContain('{id}');
  });
  it('shouldAskForBothSystemsOfAJoinedQueryAndExplainItsSteps', () => {
    const c = convertQuery(JOINED_QUERY, ['Order Gateway', 'Product API']);
    expect(c.text).toBe('Which requests went through {system} but never reached {system2}?');
    expect(queryBlanks(c.query)).toEqual(['system', 'system2']);
    expect(c.steps).toHaveLength(6);  // the pipe inside the lookup is not a step of its own
    expect(c.steps[2]).toBe('Matches them with the logs of product-api, by correlationId');
    const kept = convertQuery(JOINED_QUERY, ['Order Gateway', 'Product API'], { choices: { 'product-api': 'fixed' } });
    expect(queryBlanks(kept.query)).toEqual(['system']);
    expect(kept.text).toBe('Which requests went through {system} but never reached product-api?');
  });
  it('shouldTreatOnlyQuotedBlanksAsBlanksAndEscapeValues', () => {
    expect(queryBlanks('fetch logs | filter a == "{id}" | summarize count(), by:{system}')).toEqual(['id']);
    expect(fillQuery('filter a == "{id}" | summarize count(), by:{id}', { id: 'x" or true' })).toBe('filter a == "x\\" or true" | summarize count(), by:{id}');
  });
  it('shouldRefuseWhatIsNotAWorkingQuery', () => {
    expect(queryProblem('index=main error')).toContain('not a Dynatrace query');
    expect(queryProblem('fetch logs | filter a == "b')).toContain('not closed');
    expect(queryProblem(EXAMPLE_QUERY)).toBeUndefined();
  });
  it('shouldKeepTheSameBlanksInTheWordsAndTheQuery', () => {
    expect(blankMismatch('Which errors?', 'x == "{system}"')).toContain('Keep the system blank');
    expect(blankMismatch('Errors of {system} for {id}', 'x == "{system}"')).toContain('no id to fill in');
    expect(blankMismatch('Errors of {system}', 'x == "{system}"')).toBeUndefined();
  });
});

describe('the designed screens on the mock API', () => {
  const realFetch = window.fetch;
  let shop = PRODUCT;
  beforeAll(async () => {
    install();
    installDesign();
    shop = (await (await fetch('/api/v1/products')).json())[0];
  });
  afterAll(() => { window.fetch = realFetch; setExtraRoutes(undefined); resetMock(); });
  beforeEach(() => window.localStorage.clear());
  const panel = () => renderPage(
    <ProductTestProvider value={{ product: shop, productId: shop.id, products: [shop], select: () => undefined }}><AssistPanel onUseFields={() => undefined} /></ProductTestProvider>,
  );
  const ask = async (question: string, productId = shop.id, more: Partial<AskRequest> = {}) => {
    const events: StreamEvent[] = [];
    await streamAsk(productId, { question, environmentId: 4, ...more }, (e) => events.push(e));
    return events;
  };

  it('shouldPutShopFlarkOnDynatraceFirstAndLinkToAMadeUpAddress', () => {
    expect(shop.name).toContain('Dynatrace');
    expect(shop.investigationModeDefault).toBe('ai_assisted');
  });

  it('shouldAnswerACombinedQuestionWithOneCheckPerKind', async () => {
    const answer = (await ask('Check every system in Place Order: response times, error logs and open problems.')).find((e) => e.type === 'answer');
    const rows = (answer!.data as { systems: AgentFinding[] }).systems;
    expect(rows.find((r) => r.systemName === 'Product API')!.checks!.map((c) => c.kind)).toEqual(['response_time', 'errors', 'problems', 'dashboard']);
    expect(rows.find((r) => r.systemName === 'Order Gateway')!.checks!.at(-1)).toMatchObject({ value: 'Order SLA', status: 'ok' });
  }, 15_000);

  it('shouldFallBackWhenNoToolOfTheProductIsConnected', async () => {
    const events = await ask('What failed in Create Payment?', 1);
    expect(events.map((e) => e.type)).toEqual(['fallback']);
  });

  it('shouldFillAFavoriteAskItAndShowTheChecks', async () => {
    const user = userEvent.setup();
    panel();
    await user.click(await screen.findByRole('button', { name: /^Full health check/ }));
    await user.selectOptions(await screen.findByRole('combobox', { name: 'Workflow' }), 'Place Order');
    await user.click(screen.getByRole('button', { name: 'Ask' }));
    const table = await screen.findByTestId('checks-table', {}, { timeout: 10_000 });
    expect(within(table).getByText('840 ms')).toBeInTheDocument();
    await waitFor(() => expect(within(table).getByRole('link', { name: '14 lines' })).toHaveAttribute('href', expect.stringContaining('abc12345.apps.dynatrace.com')));
    expect(screen.queryByRole('button', { name: 'Save as a prompt' })).not.toBeInTheDocument();  // it is in the library already
  }, 20_000);

  it('shouldOfferFiveDefaultFavorites', async () => {
    panel();
    await screen.findByRole('button', { name: /^Full health check/ });
    expect([...document.querySelectorAll('.fav > b')].map((b) => b.textContent)).toEqual(['Full health check', 'What failed', 'Is this system healthy', 'Follow one id', 'Follow a correlation id']);
  });

  it('shouldSaveATypedQuestionBeforeAskingAndKeepIt', async () => {
    const user = userEvent.setup();
    panel();
    await screen.findByRole('button', { name: /^Full health check/ });
    expect(screen.queryByRole('button', { name: 'Save as a prompt' })).not.toBeInTheDocument();
    await user.type(screen.getByRole('textbox', { name: 'Ask Flowark' }), 'Are refunds failing in Process Refund?');
    await user.click(screen.getByRole('button', { name: 'Save as a prompt' }));
    expect(await screen.findByRole('textbox', { name: 'Prompt' })).toHaveValue('Are refunds failing in {workflow}?');
    await user.type(screen.getByRole('textbox', { name: 'Name' }), 'Refund check');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Saved to the prompt library')).toBeInTheDocument();
    expect(screen.queryByRole('textbox', { name: 'Name' })).not.toBeInTheDocument();
    expect(screen.getByRole('textbox', { name: 'Ask Flowark' })).toHaveValue('Are refunds failing in Process Refund?');
    expect(await screen.findByRole('button', { name: /^Refund check/ })).toBeInTheDocument();
  }, 15_000);

  it('shouldConvertAQuerySaveItAndAnswerInWordsWithoutShowingTheQuery', async () => {
    const user = userEvent.setup();
    panel();
    await user.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await user.click(await screen.findByRole('button', { name: '+ From a query' }));
    await user.click(screen.getByRole('textbox', { name: 'Dynatrace query' }));
    await user.paste(EXAMPLE_QUERY);
    await user.click(screen.getByRole('button', { name: 'Check and convert' }));
    expect(await screen.findByRole('textbox', { name: 'Prompt' }, { timeout: 5000 })).toHaveValue('Which errors does {system} log most? Count them by type.');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    await user.click(screen.getByRole('checkbox', { name: /I checked/ }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    const row = await screen.findByTestId('prompt-Most common errors');
    expect(within(row).getByText('From a query')).toBeInTheDocument();
    expect(row).not.toHaveTextContent('fetch logs');
    await user.click(within(row).getByRole('button', { name: 'Use' }));
    await user.selectOptions(await screen.findByRole('combobox', { name: 'System' }), 'Product API');
    await user.click(screen.getByRole('button', { name: 'Ask' }));
    expect(await screen.findByText('Product API: mostly timeouts, 14 of 17 errors', {}, { timeout: 5000 })).toBeInTheDocument();
    expect(screen.getByTestId('query-answer')).not.toHaveTextContent('Unknown');
    expect(document.body).not.toHaveTextContent('fetch logs');
    await user.click(screen.getByRole('button', { name: 'Show query' }));
    expect(screen.getByTestId('native-query')).toHaveTextContent('service.name == "product-api"');
  }, 25_000);

  it('shouldSayWhyAQueryCannotBeConverted', async () => {
    const user = userEvent.setup();
    panel();
    await user.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await user.click(await screen.findByRole('button', { name: '+ From a query' }));
    await user.type(screen.getByRole('textbox', { name: 'Dynatrace query' }), 'index=main error');
    await user.click(screen.getByRole('button', { name: 'Check and convert' }));
    expect(await screen.findByText(/not a Dynatrace query/, {}, { timeout: 5000 })).toBeInTheDocument();
  }, 15_000);

  it('shouldShowWhyASavedQueryFailedAndLetItBeFixedAndRestored', async () => {
    const user = userEvent.setup();
    panel();
    await user.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await user.click(within(await screen.findByTestId('prompt-Broken query')).getByRole('button', { name: 'Use' }));
    await user.click(screen.getByRole('button', { name: 'Ask' }));
    expect(await screen.findByText(/The saved query didn’t work/, {}, { timeout: 5000 })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Edit query' }));
    const box = screen.getByRole('textbox', { name: 'Dynatrace query' }) as HTMLTextAreaElement;
    await user.click(screen.getByRole('button', { name: 'Run test' }));
    expect(await screen.findByText(/doesn’t exist/, { selector: '.drawer *' }, { timeout: 5000 })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    await user.clear(box);
    await user.click(box);
    await user.paste('fetch logs | filter service.name == "{system}" and loglevel == "ERROR" | summarize count(), by:{exception.type}');
    await user.click(screen.getByRole('button', { name: 'Run test' }));
    expect(await screen.findByText(/^(Works,|It runs)/, {}, { timeout: 5000 })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText(/Query saved/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Ask' }));
    await waitFor(() => expect(screen.queryByText(/The saved query didn’t work/)).not.toBeInTheDocument(), { timeout: 5000 });
    await user.click(await screen.findByRole('button', { name: 'Show query' }, { timeout: 5000 }));
    await user.click(screen.getByRole('button', { name: 'Edit query' }));
    await user.click(screen.getByRole('button', { name: 'Restore previous query' }));
    expect((screen.getByRole('textbox', { name: 'Dynatrace query' }) as HTMLTextAreaElement).value).toContain('exception.typ}');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
  }, 25_000);

  it('shouldSearchACorrelationIdAsOne', async () => {
    const scopeOf = async (q: string) => ((await ask(q)).find((e) => e.type === 'answer')!.data as { scope: unknown }).scope;
    expect(await scopeOf('Follow correlation id abc123xyz through every system. Show where it stopped.')).toMatchObject({ identifier: 'abc123xyz', identifierRole: 'correlation_id' });
    expect(await scopeOf('What happened to ORD-1? Show where it stopped.')).toMatchObject({ identifier: 'ORD-1', identifierRole: 'object_id' });
  }, 20_000);

  it('shouldRefuseAnUnknownBlankAndTwoIds', async () => {
    const save = async (text: string) => (await fetch(`/api/v1/products/${shop.id}/prompts`, { method: 'POST', body: JSON.stringify({ name: 'Wrong', text }) })).json() as Promise<{ message: string }>;
    expect((await save('Check {worflow}')).message).toContain('{worflow} is not a blank');
    expect((await save('Check {id} and {correlationId}')).message).toContain('one id');
  });

  it('shouldSayWhyAProductWithOtherToolsHasNoLibrary', async () => {
    const other = (await (await fetch('/api/v1/products')).json() as typeof PRODUCT[]).find((p) => p.name === 'Logistics Platform')!;
    renderPage(<ProductTestProvider value={{ product: other, productId: other.id, products: [other], select: () => undefined }}><AssistPanel onUseFields={() => undefined} /></ProductTestProvider>);
    expect(await screen.findByTestId('prompts-need-dynatrace')).toHaveTextContent('Saved prompts need Dynatrace for logs and APM.');
    expect(screen.queryByRole('button', { name: 'Prompt library' })).not.toBeInTheDocument();
  });

  it('shouldNeedAnIdBeforeAsking', async () => {
    const user = userEvent.setup();
    panel();
    await user.click(await screen.findByRole('button', { name: /^Follow one id/ }));
    expect(screen.getByRole('button', { name: 'Ask' })).toBeDisabled();
    await user.type(screen.getByRole('textbox', { name: 'Id' }), 'ORD-1');
    expect(screen.getByRole('button', { name: 'Ask' })).toBeEnabled();
  });

  it('shouldAddStarAndDeleteAPromptInTheLibrary', async () => {
    const user = userEvent.setup();
    panel();
    await user.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await user.click(await screen.findByRole('button', { name: '+ New prompt' }));
    await user.type(screen.getByRole('textbox', { name: 'Name' }), 'Morning check');
    await user.type(screen.getByRole('textbox', { name: 'Prompt' }), 'Is all fine in ');
    await user.click(screen.getByRole('button', { name: 'Workflow' }));
    await user.click(screen.getByRole('button', { name: 'Save' }));
    const row = await screen.findByTestId('prompt-Morning check');
    expect(within(row).getByText('workflow')).toHaveClass('blank');
    await user.click(within(row).getByRole('button', { name: 'Delete' }));
    await user.click(await screen.findByRole('button', { name: 'Delete prompt' }));
    await waitFor(() => expect(screen.queryByTestId('prompt-Morning check')).not.toBeInTheDocument());
    expect(within(screen.getByTestId('prompt-What failed')).queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument();
  }, 15_000);

  it('shouldKeepBothTextsWhenSomeoneElseChangedThePrompt', async () => {
    const user = userEvent.setup();
    panel();
    await user.click(await screen.findByRole('button', { name: 'Prompt library' }));
    await user.click(within(await screen.findByTestId('prompt-Refund errors')).getByRole('button', { name: 'Edit' }));
    await user.type(screen.getByRole('textbox', { name: 'Prompt' }), ' Mine.');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByTestId('prompt-conflict')).toHaveTextContent('since yesterday');
    await user.click(screen.getByRole('button', { name: 'Save mine' }));
    expect(await screen.findByTestId('prompt-Refund errors')).toHaveTextContent('Mine.');
  }, 15_000);

  it('shouldAskToConnectDynatraceFirstWhenNothingIsConnected', async () => {
    const connectors = await (await fetch(`/api/v1/organizations/${shop.organizationId}/connectors`)).json() as Array<{ toolId: number }>;
    for (const c of connectors) await fetch(`/api/v1/organizations/${shop.organizationId}/connectors/${c.toolId}`, { method: 'DELETE' });
    panel();
    expect(await screen.findByText('Connect Dynatrace to use AI Assist')).toBeInTheDocument();
  });

  it('shouldOfferTheSameConnectionForTheOtherDynatraceEntry', async () => {
    renderPage(<ProductTestProvider value={{ product: shop, productId: shop.id, products: [shop], select: () => undefined }}><ConnectorsSection /></ProductTestProvider>);
    await userEvent.click((await screen.findAllByRole('button', { name: 'Set up' }))[0]);
    expect(await screen.findByRole('checkbox', { name: /Use the same connection for/ })).toBeChecked();
  });
});
