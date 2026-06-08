export default {
    darkMode: 'class',
    content: ['./index.html', './src/**/*.{vue,ts,tsx}'],
    theme: {
        extend: {
            padding: {
                'safe-bottom': 'env(safe-area-inset-bottom)',
            },
            transitionProperty: {
                width: 'width',
            },
        },
    },
};
