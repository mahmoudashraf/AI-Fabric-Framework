import { node, icon, photo, button, publicLink, sectionHeading } from './presentation.js';
import { videoEmbedUrl } from './partnership.js';

export function protectedMediaUrl(name, pathname) {
  const match = /^\/proposals\/([a-z0-9]+(?:-[a-z0-9]+)*)\/?$/.exec(pathname);
  return match && typeof name === 'string' && /^[a-z0-9]+(?:-[a-z0-9]+)*\.(?:mp4|png|jpg|webp)$/.test(name)
    ? `/proposals/${match[1]}/media/${name}` : null;
}

export function externalDemoUrl(value) {
  try {
    const url = new URL(value);
    return url.protocol === 'https:' && !url.username && !url.password && !url.search && !url.hash ? url.href : null;
  } catch { return null; }
}

const time = value => `${Math.floor(value / 60)}:${String(Math.floor(value % 60)).padStart(2, '0')}`;

export function renderPortalExperience(root, data, { openContact, appendDocument }) {
  root.classList.add('pe-proposal');
  const media = name => protectedMediaUrl(name, window.location.pathname);
  const image = (name, alt, className = '') => {
    const result = node('img', className);
    const url = media(name);
    if (url) result.src = url;
    result.alt = alt; result.loading = 'lazy'; result.decoding = 'async';
    return result;
  };
  const section = (id, eyebrow, title, subtitle) => {
    const result = node('section', 'pe-section'); result.id = id;
    result.append(node('span', 'pe-eyebrow', eyebrow), sectionHeading(title, subtitle));
    return result;
  };
  const checkList = items => node('ul', 'pe-checks', items.map(item => node('li', '', icon('circle-check'), node('span', '', item))));
  const jump = id => document.getElementById(id)?.scrollIntoView({ behavior: window.matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth', block: 'start' });
  const hero = node('header', 'pe-hero');
  const h1 = node('h1', '', data.title); h1.tabIndex = -1;
  hero.append(node('span', 'pe-eyebrow', data.eyebrow), h1, node('p', 'pe-lead', data.subtitle),
    node('div', 'pe-hero-actions', button(data.watchLabel, 'play', () => jump('recordings'), 'pv-button--blue'), button(data.discussLabel, 'calendar-days', openContact)),
    node('p', 'pe-disclaimer', data.disclaimer));

  const embed = videoEmbedUrl(data.introduction?.youtubeId);
  const recording = media(data.introduction?.file);
  const hasIntroduction = Boolean(embed || recording);
  const navigationItems = hasIntroduction ? data.navigation : [
    ...data.navigation.filter(item => item.id === 'recordings'),
    ...data.navigation.filter(item => item.id !== 'recordings'),
  ];
  const navigation = node('nav', 'pe-navigation'); navigation.setAttribute('aria-label', 'Proposal sections');
  for (const item of navigationItems) {
    const link = node('a', '', item.label); link.href = `#${item.id}`; navigation.append(link);
  }

  let intro;
  if (hasIntroduction) {
    intro = section('introduction', data.introduction.eyebrow, data.introduction.title, data.introduction.description);
    const introduction = node('div', 'pe-introduction');
    const presenter = node('div', 'pe-presenter', photo(data.presenterImage, data.presenter), node('div', '', node('strong', '', data.presenter), node('span', '', data.presenterRole)));
    introduction.append(button(data.introduction.playLabel, 'play', () => {
      if (embed) {
        const frame = node('iframe', 'pe-intro-frame'); frame.src = embed; frame.title = data.introduction.title;
        frame.referrerPolicy = 'no-referrer'; frame.allow = 'autoplay; encrypted-media; picture-in-picture; fullscreen'; frame.allowFullscreen = true;
        introduction.replaceChildren(frame);
      } else {
        const video = node('video', 'pe-intro-frame'); video.controls = true; video.playsInline = true;
        video.src = recording; video.setAttribute('aria-label', data.introduction.title);
        introduction.replaceChildren(video); video.play().catch(() => {});
      }
    }, 'pv-button--blue'));
    intro.append(introduction, presenter);
  }

  const experience = section('experience', data.experience.eyebrow, data.experience.title, data.experience.subtitle);
  const screens = node('div', 'pe-screens'); screens.setAttribute('role', 'group'); screens.setAttribute('aria-label', data.experience.title);
  const display = node('figure', 'pe-screen');
  const caption = node('figcaption'); caption.setAttribute('aria-live', 'polite');
  const screenshot = image(data.experience.steps[0].image, data.experience.steps[0].alt);
  const steps = [];
  function selectStep(index) {
    const step = data.experience.steps[index]; screenshot.src = media(step.image); screenshot.alt = step.alt;
    caption.replaceChildren(node('strong', '', step.title), node('span', '', step.text));
    for (const [i, control] of steps.entries()) control.setAttribute('aria-pressed', String(index === i));
  }
  data.experience.steps.forEach((step, index) => {
    const control = button(step.label, step.icon, () => selectStep(index)); steps.push(control); screens.append(control);
  });
  const expand = button(data.experience.expandLabel, 'expand', () => {
    const dialog = node('dialog', 'pe-image-dialog'); dialog.setAttribute('aria-label', screenshot.alt);
    const close = button('Close', null, () => dialog.close());
    dialog.append(close, image(data.experience.steps[steps.findIndex(x => x.getAttribute('aria-pressed') === 'true')].image, screenshot.alt));
    dialog.addEventListener('close', () => { dialog.remove(); expand.focus(); });
    dialog.addEventListener('click', event => { if (event.target === dialog) dialog.close(); });
    root.append(dialog); dialog.showModal();
  });
  display.append(screenshot, caption); experience.append(screens, display, expand, node('p', 'pe-caption', data.experience.notice)); selectStep(0);

  const outcomes = section('outcomes', data.outcomes.eyebrow, data.outcomes.title, data.outcomes.subtitle);
  outcomes.append(node('div', 'pe-outcomes', data.outcomes.items.map(item => node('div', '', icon(item.icon), node('h3', '', item.title), node('p', '', item.text)))), node('p', 'pe-caption', data.outcomes.measurement));

  const gallery = section('recordings', data.recordingsTitle, data.recordingsSubtitle, data.recordingsDescription);
  const chooser = node('div', 'pe-recordings'); chooser.setAttribute('role', 'group'); chooser.setAttribute('aria-label', data.recordingsTitle);
  const video = node('video', 'pe-player'); video.controls = true; video.playsInline = true; video.preload = 'none';
  const videoTitle = node('h3'); const videoDescription = node('p', 'pe-caption');
  const videoStatus = node('p', 'pe-caption'); videoStatus.setAttribute('role', 'status');
  const chapters = node('nav', 'pe-chapters'); chapters.setAttribute('aria-label', 'Recording chapters');
  const download = node('a', 'pe-download', 'Download MP4'); download.setAttribute('download', '');
  const controls = [];
  function selectRecording(index) {
    const film = data.recordings[index]; video.pause(); video.src = media(film.file); video.poster = media(film.poster);
    video.setAttribute('aria-label', film.title); videoTitle.textContent = film.title;
    videoDescription.textContent = film.description; videoStatus.textContent = ''; download.href = media(film.file);
    video.classList.toggle('pe-player--portrait', film.portrait === true);
    controls.forEach((control, i) => control.setAttribute('aria-pressed', String(index === i)));
    chapters.replaceChildren(...film.chapters.map(chapter => {
      const control = button(chapter.title, null, () => {
        const seek = () => { video.currentTime = chapter.seconds; video.play().catch(() => {}); };
        if (video.readyState) seek(); else { video.addEventListener('loadedmetadata', seek, { once: true }); video.load(); }
      });
      control.prepend(node('time', '', time(chapter.seconds))); return control;
    }));
  }
  for (const [index, film] of data.recordings.entries()) {
    const control = button('', null, () => selectRecording(index));
    control.classList.add('pe-recording');
    control.append(image(film.poster, ''), node('span', 'pe-film-copy', node('span', 'pe-film-meta', film.label, ` / ${time(film.durationSeconds)}`), node('strong', '', film.title)));
    controls.push(control); chooser.append(control);
  }
  video.addEventListener('error', () => { videoStatus.textContent = data.playbackError; });
  gallery.append(chooser, node('div', 'pe-player-layout', node('div', 'pe-player-main', video, videoTitle, videoDescription, videoStatus, download), chapters), node('p', 'pe-caption', data.recordingsNote));
  selectRecording(0);

  const architecture = section('architecture', data.architecture.eyebrow, data.architecture.title, data.architecture.subtitle);
  const engines = node('div', 'pe-engines', data.architecture.engines.map(engine => node('div', '', icon(engine.icon), node('span', 'pe-status', engine.label), node('h3', '', engine.title), checkList(engine.items))));
  architecture.append(node('div', 'pe-flow', node('div', 'pe-flow-edge', icon('monitor'), node('h3', '', data.architecture.portal.title), node('p', '', data.architecture.portal.text)), engines,
    node('div', 'pe-flow-edge pe-flow-edge--saved', icon('database'), node('h3', '', data.architecture.saved.title), node('p', '', data.architecture.saved.text))), node('p', 'pe-caption', data.architecture.note));

  const trust = section('trust', data.trust.eyebrow, data.trust.title, data.trust.subtitle);
  trust.append(node('div', 'pe-trust', data.trust.items.map(item => node('div', '', icon(item.icon), node('h3', '', item.title), node('p', '', item.text)))), node('p', 'pe-boundary', data.trust.boundary));

  const delivery = section('delivery', data.delivery.eyebrow, data.delivery.title, data.delivery.subtitle);
  delivery.append(node('ol', 'pe-delivery', data.delivery.steps.map(step => node('li', '', icon(step.icon), node('div', '', node('h3', '', step.title), node('p', '', step.text))))), node('p', 'pe-boundary', data.delivery.next));
  const next = section('next', data.next.eyebrow, data.next.title, data.next.text);
  const actions = node('div', 'pe-hero-actions', button(data.next.contactLabel, 'calendar-days', openContact, 'pv-button--blue'));
  const demo = externalDemoUrl(data.next.demoUrl);
  if (demo) actions.append(publicLink(data.next.demoLabel, demo, 'monitor'));
  next.append(actions, node('p', 'pe-caption', data.next.demoNote));
  const details = node('details', 'pv-full-details'); const body = node('div', 'pv-full-details-body');
  appendDocument(body); details.append(node('summary', '', data.detailsLabel), body);
  const overview = intro ? [intro, experience, outcomes, gallery] : [gallery, experience, outcomes];
  root.replaceChildren(hero, navigation, ...overview, architecture, trust, delivery, next, details);
}
