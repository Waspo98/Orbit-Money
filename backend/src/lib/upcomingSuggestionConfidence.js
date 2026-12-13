import { formatLocalDate } from './localDate.js';
import { daysBetween } from './upcomingSchedule.js';

const MAX_CONFIDENCE = 95;

const GIVING_CATEGORY_HINTS = [
  'charitable',
  'charity',
  'church',
  'donation',
  'donations',
  'giving',
  'nonprofit',
  'non profit',
  'tithe'
];

const BILL_CATEGORY_HINTS = [
  'bill',
  'bills',
  'electric',
  'gas',
  'insurance',
  'internet',
  'loan',
  'mortgage',
  'rent',
  'utility',
  'utilities',
  'water'
];

const SOFTWARE_CATEGORY_HINTS = [
  'app',
  'apps',
  'cloud',
  'hosting',
  'saas',
  'software',
  'subscription software',
  'tech',
  'technology'
];

const INCOME_CATEGORY_HINTS = [
  'income',
  'paycheck',
  'payroll',
  'salary',
  'wages'
];

const GROCERIES_CATEGORY_HINTS = ['grocery', 'groceries'];
const SHOPPING_CATEGORY_HINTS = ['shop', 'shopping'];
const DINING_CATEGORY_HINTS = ['dining', 'drink', 'drinks', 'restaurant', 'restaurants'];

const INCOME_MERCHANT_HINTS = [
  'payroll', 'direct dep', 'dir dep', 'salary', 'wages', 'paycheck', 'ach credit',
  'adp', 'gusto', 'paychex', 'workday', 'dfas', 'ssa treas', 'va benefit', 'irs treas'
];
const SUBSCRIPTION_MERCHANT_HINTS = [
  'netflix', 'spotify', 'hulu', 'disney', 'youtube', 'apple.com/bill', 'apple one',
  'icloud', 'google one', 'google storage', 'chatgpt', 'openai', 'claude', 'anthropic',
  'amazon prime', 'prime video', 'audible', 'kindle', 'adobe', 'microsoft 365', 'office 365',
  'github', 'dropbox', '1password', 'bitwarden', 'proton', 'nordvpn', 'expressvpn', 'patreon',
  'substack', 'nytimes', 'wsj', 'xbox', 'playstation', 'nintendo', 'steam', 'paramount',
  'peacock', 'max.com', 'hbo', 'crunchyroll', 'espn+', 'siriusxm', 'peloton', 'planet fitness',
  'costco membership', 'walmart+', 'dashpass', 'uber one', 'ring', 'nest aware', 'simplisafe', 'canva', 'notion'
];
const BILL_MERCHANT_HINTS = [
  'at&t', 'att', 'verizon', 't-mobile', 'tmobile', 'comcast', 'xfinity', 'spectrum', 'cox',
  'frontier', 'google fiber', 'starlink', 'state farm', 'geico', 'progressive', 'allstate',
  'usaa', 'liberty mutual', 'lemonade', 'duke energy', 'pg&e', 'pge', 'coned', 'dominion energy',
  'entergy', 'xcel energy', 'republic services', 'waste management', 'rocket mortgage',
  'pennymac', 'mr cooper', 'sofi', 'nelnet', 'mohela', 'hoa', 'electric', 'power', 'energy',
  'insurance', 'mortgage', 'apartment', 'rent payment', 'monthly rent', 'water dept', 'municipal'
];
const SUBSCRIPTION_CAT_HINTS = [
  'subscription', 'subscriptions', 'streaming', 'software', 'saas', 'cloud',
  'membership', 'memberships', 'app', 'apps', 'music', 'gaming', 'news', 'media', 'hosting'
];

const PAYMENT_PREFIX_RE = /^(sq|tst|sp|paypal|pp|stripe|sumup|toast|clover)[\s*.-]+/i;
const TRAILING_STORE_RE = /\s+#?\d{3,}\b.*$/i;
const LOCATION_WORD_RE = /\b(store|location|terminal|auth|pending)\s*#?\d*\b/gi;
const DATE_TOKEN_RE = /\b\d{2}\/\d{2}(\/\d{2,4})?\b/g;
const LONG_DIGITS_RE = /\b\d{4,}\b/g;
const CORP_SUFFIX_RE = /\s+(inc|llc|ltd|co|corp|corporation)\.?$/i;
const BANK_NOISE_RE = /\b(ach|pos|debit|credit|recurring|autopay|auto\s+pay|bill\s+pay|billpay|web\s+pmts?|online\s+pmts?|online\s+payment|direct\s+dep|dir\s+dep|ppd|ccd|des|indn|co\s+id|checkcard|purchase|payment|pymt|pmt|withdrawal|deposit|electronic)\b/gi;
const ALPHANUM_REF_RE = /\b[a-z0-9]*\d{3,}[a-z0-9]*\b/gi;

export function canonicalMerchantKey(raw) {
  const cleaned = String(raw || '')
    .trim()
    .replace(/\s+/g, ' ')
    .replace(PAYMENT_PREFIX_RE, '')
    .replace(TRAILING_STORE_RE, '')
    .replace(LOCATION_WORD_RE, ' ')
    .replace(DATE_TOKEN_RE, ' ')
    .replace(LONG_DIGITS_RE, ' ')
    .replace(CORP_SUFFIX_RE, '')
    .replace(/\s+/g, ' ')
    .trim();
  const stripped = cleaned
    .toLowerCase()
    .replace(/&/g, ' and ')
    .replace(BANK_NOISE_RE, ' ')
    .replace(ALPHANUM_REF_RE, ' ')
    .replace(/[^a-z0-9]+/g, ' ')
    .replace(/\s+/g, ' ')
    .trim();
  if (stripped) return stripped;
  return String(raw || '').toLowerCase().replace(/[^a-z0-9]+/g, ' ').replace(/\s+/g, ' ').trim();
}

export function inferSuggestionFrequency(averageInterval) {
  if (averageInterval >= 5 && averageInterval <= 9) return { frequency_type: 'weekly', frequency_interval: 1, frequency_unit: 'weeks' };
  if (averageInterval >= 12 && averageInterval <= 18) return { frequency_type: 'biweekly', frequency_interval: 2, frequency_unit: 'weeks' };
  if (averageInterval >= 24 && averageInterval <= 38) return { frequency_type: 'monthly', frequency_interval: 1, frequency_unit: 'months' };
  if (averageInterval >= 50 && averageInterval <= 75) return { frequency_type: 'bimonthly', frequency_interval: 2, frequency_unit: 'months' };
  if (averageInterval >= 82 && averageInterval <= 99) return { frequency_type: 'custom', frequency_interval: 3, frequency_unit: 'months' };
  if (averageInterval >= 330 && averageInterval <= 400) return { frequency_type: 'yearly', frequency_interval: 1, frequency_unit: 'months' };
  return { frequency_type: 'custom', frequency_interval: Math.round(averageInterval), frequency_unit: 'days' };
}

export function formatSuggestionReason(frequency, count) {
  if (frequency.frequency_type === 'weekly') return `Weekly · ${count} hits`;
  if (frequency.frequency_type === 'biweekly') return `Biweekly · ${count} hits`;
  if (frequency.frequency_type === 'bimonthly') return `Every 2 months · ${count} hits`;
  if (frequency.frequency_type === 'custom' && frequency.frequency_interval === 3 && frequency.frequency_unit === 'months') {
    return `Quarterly · ${count} hits`;
  }
  if (frequency.frequency_type === 'yearly') return `Yearly · ${count} hits`;
  if (frequency.frequency_type === 'monthly') return `Monthly · ${count} hits`;
  return `Recurring · ${count} hits`;
}

export function classifySuggestionKind({ merchant = '', direction = 'expense', categoryName = '', description = '' }) {
  if (String(direction || '').toLowerCase() === 'income') {
    return 'income';
  }
  const catLower = String(categoryName || '').toLowerCase();
  const combined = `${String(merchant || '').toLowerCase()} ${String(description || '').toLowerCase()}`;
  if (includesAny(combined, GIVING_CATEGORY_HINTS) || includesAny(catLower, GIVING_CATEGORY_HINTS)) {
    return 'giving';
  }
  if (includesAny(catLower, SUBSCRIPTION_CAT_HINTS)) return 'subscription';
  if (includesAny(catLower, BILL_CATEGORY_HINTS)) return 'bill';
  if (includesAny(combined, SUBSCRIPTION_MERCHANT_HINTS)) return 'subscription';
  if (includesAny(combined, BILL_MERCHANT_HINTS)) return 'bill';
  return 'bill';
}

function clamp(value, min, max) {
  return Math.max(min, Math.min(max, value));
}

function normalizeCategory(value) {
  return String(value || '')
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ')
    .trim()
    .replace(/\s+/g, ' ');
}

function isWordChar(code) {
  return (code >= 48 && code <= 57) || (code >= 97 && code <= 122);
}

function containsHint(text, hint) {
  if (!text || !hint) return false;
  const checkLeft = isWordChar(hint.charCodeAt(0));
  const checkRight = isWordChar(hint.charCodeAt(hint.length - 1));
  let idx = text.indexOf(hint);
  while (idx !== -1) {
    const leftOk = !checkLeft || idx === 0 || !isWordChar(text.charCodeAt(idx - 1));
    const end = idx + hint.length;
    const rightOk = !checkRight || end === text.length || !isWordChar(text.charCodeAt(end));
    if (leftOk && rightOk) return true;
    idx = text.indexOf(hint, idx + 1);
  }
  return false;
}

function includesAny(text, hints) {
  return hints.some((hint) => containsHint(text, hint));
}

export function categoryConfidenceScore(categoryName, direction) {
  const text = normalizeCategory(categoryName);
  if (direction === 'income' || includesAny(text, INCOME_CATEGORY_HINTS)) return 25;
  if (includesAny(text, GIVING_CATEGORY_HINTS)) return 24;
  if (includesAny(text, BILL_CATEGORY_HINTS)) return 22;
  if (includesAny(text, SOFTWARE_CATEGORY_HINTS)) return 18;
  if (includesAny(text, DINING_CATEGORY_HINTS)) return -28;
  if (includesAny(text, GROCERIES_CATEGORY_HINTS)) return -25;
  if (includesAny(text, SHOPPING_CATEGORY_HINTS)) return -22;
  return 0;
}

export function frequencyConfidenceScore(averageInterval) {
  const interval = Number(averageInterval);
  if (!Number.isFinite(interval) || interval <= 0) return -25;

  if (interval >= 6 && interval <= 8) return 22;
  if (interval >= 13 && interval <= 15) return 24;
  if (interval >= 27 && interval <= 34) return 25;
  if (interval >= 54 && interval <= 68) return 20;
  if (interval >= 82 && interval <= 99) return 20;
  if (interval >= 358 && interval <= 372) return 18;

  if (
    (interval >= 5 && interval <= 9) ||
    (interval >= 12 && interval <= 18) ||
    (interval >= 24 && interval <= 38) ||
    (interval >= 330 && interval <= 400)
  ) {
    return 8;
  }

  return -25;
}

export function repeatConfidenceScore(transactionCount) {
  const count = Number(transactionCount) || 0;
  if (count >= 5) return 20;
  if (count >= 4) return 15;
  if (count >= 3) return 10;
  if (count >= 2) return 4;
  return 0;
}

export function amountConsistencyScore(amounts) {
  const values = (Array.isArray(amounts) ? amounts : [])
    .map((amount) => Math.abs(Number(amount) || 0))
    .filter((amount) => amount > 0);
  if (values.length < 2) return 0;

  const average = values.reduce((sum, amount) => sum + amount, 0) / values.length;
  if (average <= 0) return 0;

  const maxDeviation = values.reduce(
    (max, amount) => Math.max(max, Math.abs(amount - average) / average),
    0
  );
  if (maxDeviation <= 0.1) return 15;
  if (maxDeviation <= 0.25) return 8;
  return -10;
}

export function recencyConfidenceScore(latestDate, today = formatLocalDate()) {
  const ageDays = daysBetween(latestDate, today);
  if (ageDays === null) return 0;
  if (ageDays <= 45) return 8;
  if (ageDays <= 90) return 4;
  return -8;
}

export function scoreUpcomingSuggestion({
  categoryName,
  direction,
  averageInterval,
  transactionCount,
  amounts,
  latestDate,
  today
}) {
  return clamp(
    20 +
      categoryConfidenceScore(categoryName, direction) +
      frequencyConfidenceScore(averageInterval) +
      repeatConfidenceScore(transactionCount) +
      amountConsistencyScore(amounts) +
      recencyConfidenceScore(latestDate, today),
    0,
    MAX_CONFIDENCE
  );
}
