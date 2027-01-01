document.addEventListener('submit', event => {
    const question = event.target.dataset.confirm;
    if (question && !window.confirm(question)) {
        event.preventDefault();
    }
});

document.addEventListener('change', event => {
    const name = event.target.dataset.all;
    if (name) {
        event.target.form.querySelectorAll(`input[name="${name}"]`).forEach(box => box.checked = event.target.checked);
    }
});

document.addEventListener('htmx:afterRequest', event => {
    if (event.target.id === 'add-column' && event.detail.successful && !document.querySelector('#columns [role=alert]')) {
        event.target.reset();
        event.target.elements.columnName.focus();
    }
});
